package com.example.voicegate.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Advanced fail-closed speaker decision engine:
 * - Multi-prototype Top-K scoring (handles tone/distance variations without lowering thresholds)
 * - Multi-window fusion (protects against noisy/trailing frames in an utterance)
 * - User Hierarchy tie-breaking (prioritizes lower [SpeakerInfo.priority] within [M_MARGIN])
 */
object DecisionEngine {

    private const val T_OWNER = 0.62f
    private const val T_KNOWN = 0.54f
    private const val T_LOW = 0.42f
    private const val M_MARGIN = 0.05f
    private const val TOP_K_PROTOTYPES = 5

    enum class Decision { OWNER, KNOWN, UNCERTAIN, UNKNOWN }

    data class Result(
        val speaker: String,
        val isOwner: Boolean,
        val score: Float,
        val margin: Float,
        val decision: Decision,
        val speechSeconds: Float = 0f,
        val latencyMs: Long = 0L,
        val matchedSpeaker: SpeakerInfo? = null
    ) {
        val displayName: String
            get() = if (decision == Decision.OWNER || decision == Decision.KNOWN) speaker else "Unknown"
    }

    /**
     * Backward-compatible single-embedding entry point.
     */
    fun decide(
        embedding: FloatArray,
        centroids: Map<Int, FloatArray>,
        speakers: Map<Int, SpeakerInfo>,
        tOwner: Float = T_OWNER,
        tKnown: Float = T_KNOWN
    ): Result = decideAdvanced(
        meanEmbedding = embedding,
        windowEmbeddings = listOf(embedding),
        centroids = centroids,
        prototypes = emptyMap(),
        speakers = speakers,
        tOwner = tOwner,
        tKnown = tKnown
    )

    /**
     * Multi-prototype + multi-window speaker verification.
     */
    fun decideAdvanced(
        meanEmbedding: FloatArray,
        windowEmbeddings: List<FloatArray>,
        centroids: Map<Int, FloatArray>,
        prototypes: Map<Int, List<FloatArray>>,
        speakers: Map<Int, SpeakerInfo>,
        tOwner: Float = T_OWNER,
        tKnown: Float = T_KNOWN
    ): Result {
        if (centroids.isEmpty()) {
            return Result("Unknown", false, 0f, 0f, Decision.UNKNOWN)
        }

        val normedMean = l2Normalize(meanEmbedding)
        val normedWindows = if (windowEmbeddings.isEmpty()) {
            listOf(normedMean)
        } else {
            windowEmbeddings.map { l2Normalize(it) }
        }

        val scores = centroids.map { (id, centroid) ->
            val spkProtos = prototypes[id]
            val fused = scoreSpeaker(normedMean, normedWindows, centroid, spkProtos)
            Pair(fused, id)
        }.sortedByDescending { it.first }

        val bestScore = scores[0].first
        val bestId = scores[0].second
        val margin = if (scores.size > 1) bestScore - scores[1].first else 1.0f

        val topInfo = speakers[bestId] ?: return Result("Unknown", false, bestScore, margin, Decision.UNKNOWN)

        // Hierarchy tie-breaker: if multiple enrolled speakers are within M_MARGIN of bestScore
        // AND pass their threshold, prioritize the one higher in the hierarchy (lowest priority number).
        if (scores.size > 1 && margin < M_MARGIN) {
            val qualifyingContenders = scores
                .takeWhile { (score, _) -> bestScore - score < M_MARGIN }
                .mapNotNull { (score, id) ->
                    val info = speakers[id] ?: return@mapNotNull null
                    val reqThresh = if (info.isOwner) tOwner else tKnown
                    if (score >= reqThresh) Triple(score, id, info) else null
                }

            if (qualifyingContenders.isNotEmpty()) {
                val winner = qualifyingContenders.minWith(
                    compareBy<Triple<Float, Int, SpeakerInfo>> { it.third.priority }
                        .thenByDescending { it.third.isOwner }
                        .thenByDescending { it.first }
                )
                val winInfo = winner.third
                val winDecision = if (winInfo.isOwner) Decision.OWNER else Decision.KNOWN
                return Result(winInfo.name, winInfo.isOwner, winner.first, margin, winDecision, matchedSpeaker = winInfo)
            }

            return Result(topInfo.name, topInfo.isOwner, bestScore, margin, Decision.UNKNOWN)
        }

        return if (topInfo.isOwner) {
            when {
                bestScore >= tOwner -> Result(topInfo.name, true, bestScore, margin, Decision.OWNER, matchedSpeaker = topInfo)
                bestScore >= T_LOW  -> Result(topInfo.name, true, bestScore, margin, Decision.UNCERTAIN)
                else                -> Result(topInfo.name, true, bestScore, margin, Decision.UNKNOWN)
            }
        } else {
            when {
                bestScore >= tKnown -> Result(topInfo.name, false, bestScore, margin, Decision.KNOWN, matchedSpeaker = topInfo)
                bestScore >= T_LOW  -> Result(topInfo.name, false, bestScore, margin, Decision.UNCERTAIN)
                else                -> Result(topInfo.name, false, bestScore, margin, Decision.UNKNOWN)
            }
        }
    }

    /**
     * Fuses:
     * 1. Centroid similarity on the energy-weighted mean embedding (45%)
     * 2. Top-K multi-prototype similarity against all enrollment clusters (35%)
     * 3. Best clean window similarity against centroid/prototypes (20%)
     */
    private fun scoreSpeaker(
        normedMean: FloatArray,
        normedWindows: List<FloatArray>,
        centroid: FloatArray,
        spkProtos: List<FloatArray>?
    ): Float {
        val centroidScore = dot(normedMean, centroid)

        if (spkProtos.isNullOrEmpty()) {
            val bestWin = normedWindows.maxOf { dot(it, centroid) }
            return 0.75f * centroidScore + 0.25f * bestWin
        }

        val protoSimsMean = spkProtos.map { dot(normedMean, it) }.sortedDescending()
        val k = minOf(TOP_K_PROTOTYPES, protoSimsMean.size)
        var topKSum = 0f
        for (i in 0 until k) topKSum += protoSimsMean[i]
        val topKProtoScore = topKSum / k

        // Best single window against centroid & top-3 prototypes
        val bestWindowScore = normedWindows.maxOf { win ->
            val winCent = dot(win, centroid)
            val winProtoTop = spkProtos.map { dot(win, it) }.sortedDescending()
                .take(minOf(3, spkProtos.size)).average().toFloat()
            0.5f * winCent + 0.5f * winProtoTop
        }

        return 0.45f * centroidScore + 0.35f * topKProtoScore + 0.20f * bestWindowScore
    }

    fun l2Normalize(v: FloatArray): FloatArray {
        var sumSq = 0f
        for (x in v) sumSq += x * x
        val norm = sqrt(sumSq)
        return if (norm > 1e-12f) FloatArray(v.size) { v[it] / norm } else v.copyOf()
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    fun floatArrayToBytes(arr: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        arr.forEach { buf.putFloat(it) }
        return buf.array()
    }

    fun bytesToFloatArray(bytes: ByteArray): FloatArray {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buf.getFloat() }
    }
}

data class SpeakerInfo(
    val name: String,
    val isOwner: Boolean,
    val priority: Int = 1,
    val canUnlock: Boolean = true,
    val canOpenApps: Boolean = true,
    val canCall: Boolean = true,
    val canControlDevice: Boolean = true
) {
    fun canExecute(command: VoiceCommand): Boolean = when (command) {
        is VoiceCommand.Unlock -> canUnlock
        is VoiceCommand.OpenApp, is VoiceCommand.SetTimer -> canOpenApps
        is VoiceCommand.CallContact, is VoiceCommand.SendWhatsApp -> canCall
        is VoiceCommand.LockScreen,
        is VoiceCommand.Flashlight,
        is VoiceCommand.MediaPlayPause,
        is VoiceCommand.MediaNext,
        is VoiceCommand.MediaPrev,
        is VoiceCommand.TakeScreenshot,
        is VoiceCommand.RingerMode,
        is VoiceCommand.ReadStatus -> canControlDevice
        is VoiceCommand.Unknown -> false
    }
}
