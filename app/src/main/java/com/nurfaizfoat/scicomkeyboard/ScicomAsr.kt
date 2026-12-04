package com.nurfaizfoat.scicomkeyboard

import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * Thin wrapper around the sherpa-onnx streaming Zipformer transducer.
 *
 * Everything here is blocking: create the recogniser and drive the stream from
 * a single background thread, and hand text back to the main thread yourself.
 */
class ScicomAsr(private val modelDir: File) {

    private var recognizer: OnlineRecognizer? = null

    /** Loads the ONNX models. Blocking; takes a few hundred milliseconds. */
    fun init() {
        if (recognizer != null) return

        val transducerConfig = OnlineTransducerModelConfig()
        transducerConfig.encoder = File(modelDir, "encoder.int8.onnx").absolutePath
        transducerConfig.decoder = File(modelDir, "decoder.int8.onnx").absolutePath
        transducerConfig.joiner = File(modelDir, "joiner.int8.onnx").absolutePath

        val modelConfig = OnlineModelConfig()
        modelConfig.transducer = transducerConfig
        modelConfig.tokens = File(modelDir, "tokens.txt").absolutePath
        modelConfig.modelType = "zipformer"
        modelConfig.debug = false
        modelConfig.numThreads = 1

        val recognizerConfig = OnlineRecognizerConfig()
        recognizerConfig.modelConfig = modelConfig
        recognizerConfig.decodingMethod = "greedy_search"

        // A null AssetManager selects sherpa-onnx's file loader. The asset
        // loader would abort the process on the absolute filesDir paths
        // (https://github.com/k2-fsa/sherpa-onnx/issues/2562).
        recognizer = OnlineRecognizer(null, recognizerConfig)
    }

    fun createStream(): OnlineStream = requireNotNull(recognizer).createStream("")

    fun accept(stream: OnlineStream, samples: FloatArray) {
        stream.acceptWaveform(samples, SAMPLE_RATE)
    }

    /** Decodes every chunk that is ready; call after each accept(). */
    fun decodeReady(stream: OnlineStream) {
        val active = requireNotNull(recognizer)
        while (active.isReady(stream)) active.decode(stream)
    }

    fun text(stream: OnlineStream): String = requireNotNull(recognizer).getResult(stream).text

    /** Tells the stream there is no more audio, then decodes the look-ahead. */
    fun finish(stream: OnlineStream) {
        stream.inputFinished()
        decodeReady(stream)
    }

    /** Releases one utterance's stream. The recogniser itself is reused. */
    fun release(stream: OnlineStream) {
        runCatching { stream.release() }
    }

    /** Frees the recogniser. The IME process normally dies with the service. */
    fun close() {
        runCatching { recognizer?.release() }
        recognizer = null
    }

    companion object {
        const val SAMPLE_RATE = 16000
    }
}
