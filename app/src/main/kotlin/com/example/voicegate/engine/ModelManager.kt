package com.example.voicegate.engine

import android.content.Context
import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.io.FileOutputStream

/**
 * Manages ONNX model extraction and sherpa-onnx engine instantiation:
 * - CAM++ Speaker Embedding Extractor
 * - Silero VAD
 * - Offline Whisper tiny.en (int8) for accent-tolerant speech-to-text
 */
object ModelManager {
    private const val EMBEDDING_MODEL = "3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
    private const val VAD_MODEL = "silero_vad.onnx"

    private const val WHISPER_ENCODER = "whisper/encoder.onnx"
    private const val WHISPER_DECODER = "whisper/decoder.onnx"
    private const val WHISPER_TOKENS = "whisper/tokens.txt"

    private fun copyAsset(context: Context, assetPath: String): String {
        val outFile = File(context.filesDir, assetPath)
        outFile.parentFile?.mkdirs()
        if (!outFile.exists()) {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
        }
        return outFile.absolutePath
    }

    fun createEmbeddingExtractor(context: Context): SpeakerEmbeddingExtractor {
        val modelPath = copyAsset(context, EMBEDDING_MODEL)
        val config = SpeakerEmbeddingExtractorConfig(
            model = modelPath,
            numThreads = 4,
            debug = false,
            provider = "cpu"
        )
        return SpeakerEmbeddingExtractor(assetManager = null, config = config)
    }

    fun createVad(
        context: Context,
        threshold: Float = 0.5f,
        minSpeechDuration: Float = 0.25f,
        minSilenceDuration: Float = 0.5f
    ): Vad {
        val modelPath = copyAsset(context, VAD_MODEL)
        val sileroConfig = SileroVadModelConfig(
            model = modelPath,
            threshold = threshold,
            minSpeechDuration = minSpeechDuration,
            minSilenceDuration = minSilenceDuration,
            windowSize = 512
        )
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = sileroConfig,
            sampleRate = 16000
        )
        return Vad(assetManager = null, config = vadConfig)
    }

    fun createWhisperRecognizer(context: Context): OfflineRecognizer {
        val encoder = copyAsset(context, WHISPER_ENCODER)
        val decoder = copyAsset(context, WHISPER_DECODER)
        val tokens = copyAsset(context, WHISPER_TOKENS)

        val whisperConfig = OfflineWhisperModelConfig(
            encoder = encoder,
            decoder = decoder,
            language = "en",
            task = "transcribe",
            tailPaddings = -1
        )
        val modelConfig = OfflineModelConfig(
            whisper = whisperConfig,
            tokens = tokens,
            numThreads = 4,
            debug = false,
            provider = "cpu",
            modelType = "whisper"
        )
        val recConfig = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = modelConfig,
            decodingMethod = "greedy_search"
        )
        return OfflineRecognizer(assetManager = null, config = recConfig)
    }
}
