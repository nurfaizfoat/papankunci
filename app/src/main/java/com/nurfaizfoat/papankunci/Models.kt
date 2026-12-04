package com.nurfaizfoat.papankunci

import android.content.Context
import java.io.File

/**
 * The sets of sherpa-onnx weights this keyboard can use.
 *
 * Both sets come from Scicom-intl/Tiny-Malaysian-STT-Transducer and are the
 * same architecture, exported differently: v6 sees a whole utterance at once,
 * the streaming export is chunked so words can appear while you speak.
 */
enum class ModelVariant(
    val directory: String,
    val baseUrl: String,
) {
    /** v6 (repository root), WER 9.6 whole-clip. Used by push-to-talk. */
    OFFLINE_V6(
        directory = "models/tiny-ms-v6",
        baseUrl = "https://huggingface.co/Scicom-intl/Tiny-Malaysian-STT-Transducer/resolve/main/",
    ),

    /** 320 ms streaming export, WER 13.8. Used by live dictation. */
    STREAMING_320(
        directory = "models/tiny-ms-streaming-320ms",
        baseUrl = "https://huggingface.co/Scicom-intl/Tiny-Malaysian-STT-Transducer/resolve/main/streaming/320ms/",
    ),
    ;

    val files: List<String> =
        listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")

    fun dir(context: Context): File = File(context.filesDir, directory)
}

/** How the microphone key turns speech into text. */
enum class DictationMode(val model: ModelVariant) {
    /** Hold the key, speak, release: decode the whole clip with v6. */
    PUSH_TO_TALK(ModelVariant.OFFLINE_V6),

    /** Tap to start and stop: show words from the streaming recogniser as you speak. */
    LIVE(ModelVariant.STREAMING_320),
    ;

    companion object {
        private const val KEY = "dictation_mode"

        fun read(context: Context): DictationMode {
            val stored = context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null)
            return fromStoredValue(stored)
        }

        fun write(context: Context, mode: DictationMode) {
            context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, mode.name)
                .apply()
        }

        /** Unknown or missing values fall back to the accurate default. */
        fun fromStoredValue(value: String?): DictationMode =
            entries.firstOrNull { it.name == value } ?: PUSH_TO_TALK
    }
}
