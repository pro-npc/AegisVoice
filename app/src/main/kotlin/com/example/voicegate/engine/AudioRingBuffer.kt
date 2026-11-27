package com.example.voicegate.engine

/**
 * Thread-safe circular audio buffer for 16kHz mono PCM floats.
 * Keeps the most recent [capacitySamples] (default 3.0s = 48,000 samples)
 * so speaker verification can reuse the wake-phrase audio immediately.
 */
class AudioRingBuffer(private val capacitySamples: Int = 48000) {
    private val buffer = FloatArray(capacitySamples)
    private var writePos = 0
    private var totalWritten = 0L

    @Synchronized
    fun write(samples: FloatArray, count: Int = samples.size) {
        if (count <= 0) return
        if (count >= capacitySamples) {
            System.arraycopy(samples, count - capacitySamples, buffer, 0, capacitySamples)
            writePos = 0
            totalWritten += count
            return
        }
        val firstPart = minOf(count, capacitySamples - writePos)
        System.arraycopy(samples, 0, buffer, writePos, firstPart)
        val remaining = count - firstPart
        if (remaining > 0) {
            System.arraycopy(samples, firstPart, buffer, 0, remaining)
        }
        writePos = (writePos + count) % capacitySamples
        totalWritten += count
    }

    @Synchronized
    fun snapshotLast(numSamples: Int = capacitySamples): FloatArray {
        val available = minOf(numSamples.toLong(), totalWritten, capacitySamples.toLong()).toInt()
        if (available == 0) return FloatArray(0)
        val out = FloatArray(available)
        val start = (writePos - available + capacitySamples) % capacitySamples
        val firstPart = minOf(available, capacitySamples - start)
        System.arraycopy(buffer, start, out, 0, firstPart)
        val remaining = available - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, out, firstPart, remaining)
        }
        return out
    }

    @Synchronized
    fun clear() {
        buffer.fill(0f)
        writePos = 0
        totalWritten = 0L
    }
}
