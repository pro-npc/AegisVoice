package com.example.voicegate.engine

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Records 16kHz mono PCM audio and returns DC-removed FloatArray samples in [-1.0, 1.0].
 * Prefers VOICE_RECOGNITION audio source (disables AGC/noise suppression distortion)
 * and falls back to MIC / PCM_16BIT if unsupported on a device.
 */
class AudioRecorder {
    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
    }

    @Volatile
    private var recording = false

    private fun createAudioRecord(): Pair<AudioRecord, Boolean> {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        val encodings = listOf(
            AudioFormat.ENCODING_PCM_FLOAT to true,
            AudioFormat.ENCODING_PCM_16BIT to false
        )

        for ((encoding, isFloat) in encodings) {
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, encoding)
            if (minBuf <= 0) continue
            val bytesPerSample = if (isFloat) 4 else 2
            val bufferBytes = maxOf(minBuf * 2, SAMPLE_RATE * bytesPerSample)

            for (source in sources) {
                val rec = AudioRecord(source, SAMPLE_RATE, CHANNEL, encoding, bufferBytes)
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec to isFloat
                }
                rec.release()
            }
        }
        throw IllegalStateException("Failed to initialize AudioRecord at 16kHz mono")
    }

    /**
     * Record for a fixed duration and return DC-centered PCM samples.
     */
    suspend fun recordFixed(durationSeconds: Int, onProgress: (Float) -> Unit = {}): FloatArray =
        withContext(Dispatchers.IO) {
            val totalSamples = SAMPLE_RATE * durationSeconds
            val (rec, isFloat) = createAudioRecord()
            val allSamples = FloatArray(totalSamples)
            var offset = 0

            rec.startRecording()
            recording = true

            try {
                val chunkSize = 1600 // 100ms chunks at 16kHz
                val floatChunk = if (isFloat) FloatArray(chunkSize) else null
                val shortChunk = if (!isFloat) ShortArray(chunkSize) else null

                while (offset < totalSamples && recording && isActive) {
                    val toRead = minOf(chunkSize, totalSamples - offset)
                    val read = if (isFloat) {
                        rec.read(floatChunk!!, 0, toRead, AudioRecord.READ_BLOCKING)
                    } else {
                        rec.read(shortChunk!!, 0, toRead, AudioRecord.READ_BLOCKING)
                    }

                    if (read > 0) {
                        if (isFloat) {
                            System.arraycopy(floatChunk!!, 0, allSamples, offset, read)
                        } else {
                            val src = shortChunk!!
                            for (i in 0 until read) {
                                allSamples[offset + i] = src[i] / 32768f
                            }
                        }
                        offset += read
                        onProgress(offset.toFloat() / totalSamples)
                    }
                }
            } finally {
                try {
                    rec.stop()
                } catch (_: IllegalStateException) {
                }
                rec.release()
                recording = false
            }

            val result = if (offset < totalSamples) allSamples.copyOf(offset) else allSamples
            removeDcOffset(result)
            result
        }

    fun stop() {
        recording = false
    }

    private fun removeDcOffset(samples: FloatArray) {
        if (samples.isEmpty()) return
        var sum = 0.0
        for (s in samples) sum += s
        val mean = (sum / samples.size).toFloat()
        if (kotlin.math.abs(mean) > 1e-5f) {
            for (i in samples.indices) {
                samples[i] -= mean
            }
        }
    }
}
