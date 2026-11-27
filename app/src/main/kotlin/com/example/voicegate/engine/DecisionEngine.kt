package com.example.voicegate.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Fail-closed speaker decision logic with User Hierarchy tie-breaking.
 * When multiple enrolled speakers score above their threshold within [M_MARGIN],
 * the speaker higher in the hierarchy (lower [SpeakerInfo.priority]) wins.
 */
object DecisionEngine {

    private const val T_OWNER = 0.54f
    private const val T_KNOWN = 0.46f
    private const val T_LOW = 0.35f
    private const val M_MARGIN = 0.05f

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

    fun decide(
        embedding: FloatArray,
        centroids: Map<Int, FloatArray>,
        speakers: Map<Int, SpeakerInfo>,
        tOwner: Float = T_OWNER,
        tKnown: Float = T_KNOWN
    ): Result {
        if (centroids.isEmpty()) {
            return Result("Unknown", false, 0f, 0f, Decision.UNKNOWN)
        }

        val normed = l2Normalize(embedding)

        val scores = centroids.map { (id, centroid) ->
            Pair(dot(normed, centroid), id)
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

            // Tied below threshold -> fail closed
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
        is VoiceCommand.CallContact -> canCall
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
