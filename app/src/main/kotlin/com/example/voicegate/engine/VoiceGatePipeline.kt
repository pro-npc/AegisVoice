package com.example.voicegate.engine

import android.content.Context
import com.example.voicegate.db.*
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.Vad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Core VoiceGate pipeline — VAD -> windowed L2-normalized CAM++ embeddings ->
 * outlier removal -> centroid scoring -> fail-closed decision.
 */
class VoiceGatePipeline private constructor(
    private val context: Context,
    private val db: VoiceGateDatabase
) {
    companion object {
        @Volatile
        private var INSTANCE: VoiceGatePipeline? = null

        fun getInstance(context: Context): VoiceGatePipeline {
            return INSTANCE ?: synchronized(this) {
                val appCtx = context.applicationContext
                INSTANCE ?: VoiceGatePipeline(appCtx, VoiceGateDatabase.getInstance(appCtx))
                    .also { INSTANCE = it }
            }
        }
    }
    private lateinit var extractor: SpeakerEmbeddingExtractor
    private lateinit var vad: Vad
    private val pipelineMutex = Mutex()
    @Volatile
    private var initialized = false

    // In-memory cache of centroids, prototype embeddings, and speaker metadata for fast identify()
    @Volatile
    private var cachedCentroids: Map<Int, FloatArray>? = null
    @Volatile
    private var cachedPrototypes: Map<Int, List<FloatArray>>? = null
    @Volatile
    private var cachedSpeakers: Map<Int, SpeakerInfo>? = null

    suspend fun init() = withContext(Dispatchers.IO) {
        pipelineMutex.withLock {
            if (!initialized) {
                extractor = ModelManager.createEmbeddingExtractor(context)
                vad = ModelManager.createVad(context, threshold = 0.30f, minSpeechDuration = 0.15f)
                refreshCacheLocked()
                initialized = true
            }
        }
    }

    private suspend fun refreshCacheLocked() {
        val centroidEntities = db.centroidDao().getAll()
        val speakers = db.speakerDao().getAll()

        val centroids = HashMap<Int, FloatArray>(centroidEntities.size)
        val protos = HashMap<Int, List<FloatArray>>(centroidEntities.size)
        for (c in centroidEntities) {
            centroids[c.speakerId] = DecisionEngine.bytesToFloatArray(c.centroid)
            val allEmbs = db.embeddingDao().getBySpeaker(c.speakerId)
                .map { DecisionEngine.l2Normalize(DecisionEngine.bytesToFloatArray(it.vector)) }
            if (allEmbs.isNotEmpty()) {
                protos[c.speakerId] = allEmbs
            }
        }

        val speakerInfoMap = HashMap<Int, SpeakerInfo>(speakers.size)
        for (s in speakers) {
            speakerInfoMap[s.id] = SpeakerInfo(
                name = s.name,
                isOwner = s.isOwner,
                priority = s.priority,
                canUnlock = s.canUnlock,
                canOpenApps = s.canOpenApps,
                canCall = s.canCall,
                canControlDevice = s.canControlDevice
            )
        }

        cachedCentroids = centroids
        cachedPrototypes = protos
        cachedSpeakers = speakerInfoMap
    }

    // --- ENROLLMENT ---

    data class EnrollResult(val success: Boolean, val message: String, val totalWindows: Int = 0)

    suspend fun enroll(
        name: String,
        isOwner: Boolean,
        audio: FloatArray,
        canUnlock: Boolean = isOwner,
        canOpenApps: Boolean = isOwner,
        canCall: Boolean = isOwner,
        canControlDevice: Boolean = true
    ): EnrollResult =
        withContext(Dispatchers.IO) {
            if (!initialized) init()

            pipelineMutex.withLock {
                // 1. Run VAD
                val segments = runVad(audio)
                if (segments.isEmpty()) {
                    return@withLock EnrollResult(false, "No speech detected.")
                }

                val rawSpeech = concatenate(segments)
                val speechSeconds = rawSpeech.size / 16000f

                if (speechSeconds < 3f) {
                    return@withLock EnrollResult(
                        false,
                        "Not enough speech: ${String.format("%.1f", speechSeconds)}s. Need at least 3s."
                    )
                }

                if (isClipped(rawSpeech)) {
                    return@withLock EnrollResult(
                        false,
                        "Audio is heavily clipped. Please hold the mic slightly farther away."
                    )
                }

                // Gentle RMS gain normalization so close & arm's-length speech match cleanly
                val speech = normalizeGain(rawSpeech)

                val warning = if (speechSeconds < 10f) {
                    "Warning: Only ${String.format("%.1f", speechSeconds)}s of speech. "
                } else ""

                // 2. Windowing (3s windows, 50% overlap) with immediate L2-normalization
                val windowSamples = 3 * 16000
                val stepSamples = (1.5 * 16000).toInt()
                val embeddings = mutableListOf<FloatArray>()
                var idx = 0
                while (idx + windowSamples <= speech.size) {
                    val chunk = speech.copyOfRange(idx, idx + windowSamples)
                    embeddings.add(DecisionEngine.l2Normalize(extractEmbedding(chunk)))
                    idx += stepSamples
                }

                if (embeddings.isEmpty()) {
                    return@withLock EnrollResult(false, "Could not extract embeddings.")
                }

                // 3. Outlier removal using true cosine similarity
                val meanNorm = DecisionEngine.l2Normalize(computeMean(embeddings))
                val cosSims = embeddings.map { dot(it, meanNorm) }
                val avg = cosSims.average().toFloat()
                val std = sqrt(cosSims.map { (it - avg) * (it - avg) }.average()).toFloat()
                val threshold = maxOf(0.5f, avg - 2f * std)
                val filtered = embeddings.filterIndexed { i, _ -> cosSims[i] > threshold }

                if (filtered.isEmpty()) {
                    return@withLock EnrollResult(false, "All windows rejected as outliers.")
                }

                // 4. Save to database
                val existing = db.speakerDao().getByName(name)
                val speakerId: Int
                val isNew: Boolean

                if (existing != null) {
                    speakerId = existing.id
                    isNew = false
                    if (existing.isOwner != isOwner) {
                        db.speakerDao().updateOwner(speakerId, isOwner)
                    }
                    db.speakerDao().updatePermissions(speakerId, canUnlock, canOpenApps, canCall, canControlDevice)
                } else {
                    val nextPriority = db.speakerDao().getMaxPriority() + 1
                    speakerId = db.speakerDao().insert(
                        SpeakerEntity(
                            name = name,
                            isOwner = isOwner,
                            priority = nextPriority,
                            canUnlock = canUnlock,
                            canOpenApps = canOpenApps,
                            canCall = canCall,
                            canControlDevice = canControlDevice
                        )
                    ).toInt()
                    isNew = true
                }

                for (normed in filtered) {
                    db.embeddingDao().insert(
                        EmbeddingEntity(
                            speakerId = speakerId,
                            vector = DecisionEngine.floatArrayToBytes(normed),
                            sourceLabel = "enroll",
                            speechSeconds = 3.0f
                        )
                    )
                }

                // Rebuild centroid from ALL stored embeddings
                val allEmbeddings = db.embeddingDao().getBySpeaker(speakerId)
                    .map { DecisionEngine.bytesToFloatArray(it.vector) }
                val finalCentroid = DecisionEngine.l2Normalize(computeMean(allEmbeddings))
                val centroidBytes = DecisionEngine.floatArrayToBytes(finalCentroid)
                db.centroidDao().upsert(
                    CentroidEntity(
                        speakerId = speakerId,
                        centroid = centroidBytes,
                        frozenCentroid = centroidBytes,
                        nEmbeddings = allEmbeddings.size
                    )
                )

                refreshCacheLocked()

                val label = if (isNew) "new" else "appended"
                EnrollResult(
                    true,
                    "${warning}Enrolled $name ($label): +${filtered.size} windows, ${allEmbeddings.size} total.",
                    allEmbeddings.size
                )
            }
        }

    // --- IDENTIFICATION ---

    suspend fun identify(audio: FloatArray, ownerThreshold: Float = 0.65f): DecisionEngine.Result =
        withContext(Dispatchers.IO) {
            if (!initialized) init()

            val startNs = System.nanoTime()

            pipelineMutex.withLock {
                // Reload cache if empty (e.g., enrolled from another component)
                if (cachedCentroids.isNullOrEmpty()) {
                    refreshCacheLocked()
                }

                // Remove DC offset so live service audio matches enrollment audio
                val cleaned = removeDcOffsetCopy(audio)

                // 1. VAD
                val segments = runVad(cleaned)
                if (segments.isEmpty()) {
                    return@withLock DecisionEngine.Result("Unknown", false, 0f, 0f, DecisionEngine.Decision.UNKNOWN)
                }

                val rawSpeech = concatenate(segments)
                val speechSeconds = rawSpeech.size / 16000f

                // Fail-closed: require at least 0.5s of speech and non-clipped audio
                if (speechSeconds < 0.5f || isClipped(rawSpeech)) {
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    return@withLock DecisionEngine.Result(
                        "Unknown", false, 0f, 0f, DecisionEngine.Decision.UNKNOWN,
                        speechSeconds = speechSeconds, latencyMs = elapsedMs
                    )
                }

                val speech = normalizeGain(rawSpeech)

                // 2. Multi-scale energy-weighted windowing (2.0s windows, 1.0s step + full clip)
                val windowSamples = 2 * 16000
                val stepSamples = 1 * 16000
                val windowEmbs = mutableListOf<FloatArray>()
                val windowWeights = mutableListOf<Float>()

                if (speech.size >= windowSamples) {
                    var idx = 0
                    while (idx + windowSamples <= speech.size) {
                        val chunk = speech.copyOfRange(idx, idx + windowSamples)
                        val rms = computeRms(chunk)
                        if (rms > 0.005f) {
                            windowEmbs.add(DecisionEngine.l2Normalize(extractEmbedding(chunk)))
                            windowWeights.add(rms)
                        }
                        idx += stepSamples
                    }
                }
                if (windowEmbs.isEmpty()) {
                    windowEmbs.add(DecisionEngine.l2Normalize(extractEmbedding(speech)))
                    windowWeights.add(1.0f)
                }

                val emb = DecisionEngine.l2Normalize(computeWeightedMean(windowEmbs, windowWeights))

                // 3. Score against cached centroids + multi-prototype clusters
                val centroids = cachedCentroids ?: emptyMap()
                val prototypes = cachedPrototypes ?: emptyMap()
                val speakerInfoMap = cachedSpeakers ?: emptyMap()

                // 4. Decide with multi-prototype + multi-window fusion
                val res = DecisionEngine.decideAdvanced(
                    meanEmbedding = emb,
                    windowEmbeddings = windowEmbs,
                    centroids = centroids,
                    prototypes = prototypes,
                    speakers = speakerInfoMap,
                    tOwner = ownerThreshold
                )

                // 5. Drift-guarded adaptive update for high-confidence OWNER matches
                if (res.decision == DecisionEngine.Decision.OWNER &&
                    res.score >= 0.78f &&
                    speechSeconds >= 1.5f
                ) {
                    val ownerEntry = speakerInfoMap.entries.firstOrNull { it.value.name == res.speaker }
                    if (ownerEntry != null) {
                        val ownerId = ownerEntry.key
                        val entity = db.centroidDao().getBySpeaker(ownerId)
                        val current = centroids[ownerId]
                        if (entity != null && current != null) {
                            val frozen = DecisionEngine.bytesToFloatArray(entity.frozenCentroid)
                            val alpha = 0.01f
                            val blended = FloatArray(current.size) { i ->
                                (1f - alpha) * current[i] + alpha * emb[i]
                            }
                            val candidate = DecisionEngine.l2Normalize(blended)
                            val drift = 1f - dot(frozen, candidate)
                            if (drift <= 0.15f) {
                                db.centroidDao().upsert(
                                    entity.copy(
                                        centroid = DecisionEngine.floatArrayToBytes(candidate),
                                        updatedAt = System.currentTimeMillis()
                                    )
                                )
                                cachedCentroids = centroids.toMutableMap().apply { put(ownerId, candidate) }
                            }
                        }
                    }
                }

                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                res.copy(speechSeconds = speechSeconds, latencyMs = elapsedMs)
            }
        }

    suspend fun reloadCache() = withContext(Dispatchers.IO) {
        pipelineMutex.withLock {
            refreshCacheLocked()
        }
    }

    suspend fun moveSpeakerPriority(speakerId: Int, moveUp: Boolean) = withContext(Dispatchers.IO) {
        pipelineMutex.withLock {
            val all = db.speakerDao().getAll()
            val idx = all.indexOfFirst { it.id == speakerId }
            if (idx == -1) return@withLock
            val swapIdx = if (moveUp) idx - 1 else idx + 1
            if (swapIdx !in all.indices) return@withLock

            val current = all[idx]
            val target = all[swapIdx]
            db.speakerDao().updatePriority(current.id, target.priority)
            db.speakerDao().updatePriority(target.id, current.priority)
            refreshCacheLocked()
        }
    }

    suspend fun updateSpeakerPermissions(
        speakerId: Int,
        canUnlock: Boolean,
        canOpenApps: Boolean,
        canCall: Boolean,
        canControlDevice: Boolean
    ) = withContext(Dispatchers.IO) {
        pipelineMutex.withLock {
            db.speakerDao().updatePermissions(speakerId, canUnlock, canOpenApps, canCall, canControlDevice)
            refreshCacheLocked()
        }
    }

    // --- DELETE ---
    suspend fun deleteSpeaker(name: String) = withContext(Dispatchers.IO) {
        pipelineMutex.withLock {
            db.speakerDao().deleteByName(name)
            refreshCacheLocked()
        }
    }

    suspend fun getSpeakers() = withContext(Dispatchers.IO) {
        db.speakerDao().getAll()
    }

    // --- Internal helpers ---

    private fun runVad(audio: FloatArray): List<FloatArray> {
        val segments = mutableListOf<FloatArray>()
        val windowSize = 512
        var idx = 0
        val padded = FloatArray(windowSize)

        while (idx < audio.size) {
            val remaining = audio.size - idx
            if (remaining >= windowSize) {
                vad.acceptWaveform(audio.copyOfRange(idx, idx + windowSize))
            } else {
                padded.fill(0f)
                System.arraycopy(audio, idx, padded, 0, remaining)
                vad.acceptWaveform(padded)
            }
            idx += windowSize

            while (!vad.empty()) {
                segments.add(vad.front().samples)
                vad.pop()
            }
        }

        vad.flush()
        while (!vad.empty()) {
            segments.add(vad.front().samples)
            vad.pop()
        }
        vad.reset()

        return segments
    }

    private fun extractEmbedding(samples: FloatArray): FloatArray {
        val stream = extractor.createStream()
        stream.acceptWaveform(samples, 16000)
        stream.inputFinished()
        return extractor.compute(stream)
    }

    private fun computeRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) sumSq += s * s
        return sqrt((sumSq / samples.size).toFloat())
    }

    /**
     * Gentle RMS gain normalization to target 0.08f (clamped 1x..5x so pure silence/noise isn't over-amplified).
     */
    private fun normalizeGain(samples: FloatArray): FloatArray {
        val rms = computeRms(samples)
        if (rms < 0.002f) return samples
        val gain = (0.08f / rms).coerceIn(1.0f, 5.0f)
        if (gain <= 1.05f) return samples
        return FloatArray(samples.size) { (samples[it] * gain).coerceIn(-0.98f, 0.98f) }
    }

    private fun computeWeightedMean(vectors: List<FloatArray>, weights: List<Float>): FloatArray {
        val dim = vectors[0].size
        val mean = FloatArray(dim)
        var totalWeight = 0f
        for (idx in vectors.indices) {
            val w = weights[idx]
            totalWeight += w
            val v = vectors[idx]
            for (i in mean.indices) mean[i] += v[i] * w
        }
        val inv = if (totalWeight > 0f) 1f / totalWeight else 1f / vectors.size
        for (i in mean.indices) mean[i] *= inv
        return mean
    }

    private fun removeDcOffsetCopy(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return samples
        var sum = 0.0
        for (s in samples) sum += s
        val mean = (sum / samples.size).toFloat()
        if (abs(mean) <= 1e-5f) return samples
        return FloatArray(samples.size) { samples[it] - mean }
    }

    private fun isClipped(samples: FloatArray): Boolean {
        if (samples.isEmpty()) return false
        var clipped = 0
        for (s in samples) {
            if (abs(s) >= 0.99f) clipped++
        }
        return clipped.toFloat() / samples.size > 0.05f
    }

    private fun concatenate(segments: List<FloatArray>): FloatArray {
        val total = segments.sumOf { it.size }
        val result = FloatArray(total)
        var offset = 0
        for (seg in segments) {
            System.arraycopy(seg, 0, result, offset, seg.size)
            offset += seg.size
        }
        return result
    }

    private fun computeMean(vectors: List<FloatArray>): FloatArray {
        val dim = vectors[0].size
        val mean = FloatArray(dim)
        for (v in vectors) {
            for (i in mean.indices) mean[i] += v[i]
        }
        val inv = 1f / vectors.size
        for (i in mean.indices) mean[i] *= inv
        return mean
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }
}
