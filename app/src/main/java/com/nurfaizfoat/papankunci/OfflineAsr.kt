package com.nurfaizfoat.papankunci

import com.k2fsa.sherpa.onnx.OfflineCohereTranscribeModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File

/**
 * Whole-utterance wrapper around the selected offline [ModelVariant].
 *
 * Unlike [StreamingAsr], there are no partial results: hand it all the samples
 * recorded during a push-to-talk press and it returns the finished sentence.
 * Everything here is blocking, so call it from a background thread.
 */
class OfflineAsr(
    private val modelDir: File,
    private val variant: ModelVariant = ModelVariant.OFFLINE_V6,
) {

    private var recognizer: OfflineRecognizer? = null

    /** Loads the ONNX models. Blocking; takes a few hundred milliseconds. */
    fun init() {
        if (recognizer != null) return

        val modelConfig = OfflineModelConfig().apply {
            debug = false
            numThreads = 1
            when (variant.kind) {
                ModelKind.ZIPFORMER_TRANSDUCER -> {
                    transducer = OfflineTransducerModelConfig().apply {
                        encoder = File(modelDir, variant.files[0]).absolutePath
                        decoder = File(modelDir, variant.files[1]).absolutePath
                        joiner = File(modelDir, variant.files[2]).absolutePath
                    }
                    tokens = File(modelDir, variant.files[3]).absolutePath
                    modelType = if (variant == ModelVariant.VOXNEXUS_24M_EN) "zipformer2" else "zipformer"
                }

                ModelKind.MOONSHINE -> {
                    moonshine = OfflineMoonshineModelConfig().apply {
                        preprocessor = File(modelDir, "preprocess.onnx").absolutePath
                        encoder = File(modelDir, "encode.int8.onnx").absolutePath
                        uncachedDecoder = File(modelDir, "uncached_decode.int8.onnx").absolutePath
                        cachedDecoder = File(modelDir, "cached_decode.int8.onnx").absolutePath
                    }
                    tokens = File(modelDir, "tokens.txt").absolutePath
                }

                ModelKind.QWEN3_ASR -> {
                    qwen3Asr = OfflineQwen3AsrModelConfig().apply {
                        convFrontend = File(modelDir, "conv_frontend.onnx").absolutePath
                        encoder = File(modelDir, "encoder.int8.onnx").absolutePath
                        decoder = File(modelDir, "decoder.int8.onnx").absolutePath
                        tokenizer = File(modelDir, "tokenizer").absolutePath
                    }
                }

                ModelKind.COHERE_TRANSCRIBE -> {
                    cohereTranscribe = OfflineCohereTranscribeModelConfig().apply {
                        encoder = File(modelDir, "encoder.onnx").absolutePath
                        decoder = File(modelDir, "decoder.onnx").absolutePath
                        language = "en"
                        usePunct = true
                        useItn = true
                    }
                    tokens = File(modelDir, "tokens.txt").absolutePath
                }
            }
        }

        val recognizerConfig = OfflineRecognizerConfig()
        recognizerConfig.modelConfig = modelConfig
        recognizerConfig.decodingMethod = "greedy_search"

        // A null AssetManager selects sherpa-onnx's file loader; the asset
        // loader would abort on the absolute filesDir paths.
        recognizer = OfflineRecognizer(null, recognizerConfig)
    }

    /**
     * Decodes one utterance. [samples] are mono float32 at [StreamingAsr.SAMPLE_RATE];
     * v6 is trained on clips up to roughly 30 seconds.
     */
    fun transcribe(samples: FloatArray): String {
        val active = requireNotNull(recognizer) { "OfflineAsr.init() has not run" }
        val stream = active.createStream()
        return try {
            stream.acceptWaveform(samples, StreamingAsr.SAMPLE_RATE)
            active.decode(stream)
            active.getResult(stream).text
        } finally {
            runCatching { stream.release() }
        }
    }

    /** Frees the recogniser. The IME process normally dies with the service. */
    fun close() {
        runCatching { recognizer?.release() }
        recognizer = null
    }
}
