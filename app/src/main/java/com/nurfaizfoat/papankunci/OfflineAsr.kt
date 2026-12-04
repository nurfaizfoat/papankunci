package com.nurfaizfoat.papankunci

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File

/**
 * Whole-utterance wrapper around the v6 Tiny Malaysian transducer.
 *
 * Unlike [StreamingAsr], there are no partial results: hand it all the samples
 * recorded during a push-to-talk press and it returns the finished sentence.
 * Everything here is blocking, so call it from a background thread.
 */
class OfflineAsr(private val modelDir: File) {

    private var recognizer: OfflineRecognizer? = null

    /** Loads the ONNX models. Blocking; takes a few hundred milliseconds. */
    fun init() {
        if (recognizer != null) return

        val transducerConfig = OfflineTransducerModelConfig()
        transducerConfig.encoder = File(modelDir, "encoder.int8.onnx").absolutePath
        transducerConfig.decoder = File(modelDir, "decoder.int8.onnx").absolutePath
        transducerConfig.joiner = File(modelDir, "joiner.int8.onnx").absolutePath

        val modelConfig = OfflineModelConfig()
        modelConfig.transducer = transducerConfig
        modelConfig.tokens = File(modelDir, "tokens.txt").absolutePath
        modelConfig.modelType = "zipformer"
        modelConfig.debug = false
        modelConfig.numThreads = 1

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
