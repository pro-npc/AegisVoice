package com.example.voicegate.engine

import android.content.Context
import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.io.FileOutputStream

/**
 * Manages ONNX model extraction and sherpa-onnx engine instantiation:
 * - CAM++ Speaker Embedding Extractor
 * - Silero VAD
 * - Streaming Zipformer English ASR (OnlineRecognizer with hotword boosting)
 */
object ModelManager {
    private const val EMBEDDING_MODEL = "3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
    private const val VAD_MODEL = "silero_vad.onnx"

    private const val ASR_ENCODER = "asr/encoder.onnx"
    private const val ASR_DECODER = "asr/decoder.onnx"
    private const val ASR_JOINER = "asr/joiner.onnx"
    private const val ASR_TOKENS = "asr/tokens.txt"

    private val CORE_COMMAND_HOTWORDS = listOf(
        "open", "unlock", "lock", "call", "flashlight", "torch",
        "screenshot", "youtube", "whatsapp", "camera", "chrome",
        "silent", "vibrate", "battery", "timer", "pause", "next"
    )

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
        minSpeechDuration: Float = 0.25f
    ): Vad {
        val modelPath = copyAsset(context, VAD_MODEL)
        val sileroConfig = SileroVadModelConfig(
            model = modelPath,
            threshold = threshold,
            minSpeechDuration = minSpeechDuration,
            minSilenceDuration = 0.5f,
            windowSize = 512
        )
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = sileroConfig,
            sampleRate = 16000
        )
        return Vad(assetManager = null, config = vadConfig)
    }

    fun createOnlineRecognizer(
        context: Context,
        wakePhrases: List<String> = listOf("Arise", "Alpha", "Arise Alpha")
    ): OnlineRecognizer {
        val encoder = copyAsset(context, ASR_ENCODER)
        val decoder = copyAsset(context, ASR_DECODER)
        val joiner = copyAsset(context, ASR_JOINER)
        val tokens = copyAsset(context, ASR_TOKENS)

        val tokenizer = BpeTokenizer(File(tokens), lowercase = true)
        val allHotwords = (wakePhrases + CORE_COMMAND_HOTWORDS).distinct()
        val hotwordsFile = tokenizer.buildHotwordsFile(
            allHotwords,
            File(context.filesDir, "asr/hotwords.txt")
        )

        val transducer = OnlineTransducerModelConfig(
            encoder = encoder,
            decoder = decoder,
            joiner = joiner
        )
        val modelConfig = OnlineModelConfig(
            transducer = transducer,
            tokens = tokens,
            numThreads = 4,
            debug = false,
            provider = "cpu",
            modelType = ""
        )
        val endpointConfig = EndpointConfig(
            rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.4f, minUtteranceLength = 0.0f),
            rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = 0.9f, minUtteranceLength = 0.0f),
            rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = 12.0f)
        )
        val recConfig = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = modelConfig,
            endpointConfig = endpointConfig,
            enableEndpoint = true,
            decodingMethod = "modified_beam_search",
            maxActivePaths = 4,
            hotwordsFile = hotwordsFile.absolutePath,
            hotwordsScore = 2.5f
        )
        return OnlineRecognizer(assetManager = null, config = recConfig)
    }
}
