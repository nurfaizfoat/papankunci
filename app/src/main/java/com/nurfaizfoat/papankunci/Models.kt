package com.nurfaizfoat.papankunci

import android.content.Context
import java.io.File

/** Recognizer architecture used by [OfflineAsr] or [StreamingAsr]. */
enum class ModelKind {
    ZIPFORMER_TRANSDUCER,
    MOONSHINE,
    QWEN3_ASR,
    COHERE_TRANSCRIBE,
}

/**
 * The sets of sherpa-onnx weights this keyboard can use.
 *
 * Push-to-talk can use Scicom Tiny Malaysian STT (default), Moonshine Tiny EN,
 * or Qwen3-ASR 0.6B; live dictation uses the 320 ms streaming Malaysian export.
 */
enum class ModelVariant(
    val directory: String,
    val baseUrl: String,
    val kind: ModelKind,
    val files: List<String>,
) {
    /** v6 (repository root), WER 9.6 whole-clip. Default for push-to-talk. */
    OFFLINE_V6(
        directory = "models/tiny-ms-v6",
        baseUrl = "https://huggingface.co/Scicom-intl/Tiny-Malaysian-STT-Transducer/resolve/main/",
        kind = ModelKind.ZIPFORMER_TRANSDUCER,
        files = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
    ),

    /** Ultra-lightweight English edge model (~34M params, INT8). */
    MOONSHINE_TINY_EN(
        directory = "models/moonshine-tiny-en-int8",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/main/",
        kind = ModelKind.MOONSHINE,
        files = listOf(
            "preprocess.onnx",
            "encode.int8.onnx",
            "cached_decode.int8.onnx",
            "uncached_decode.int8.onnx",
            "tokens.txt",
        ),
    ),

    /** Multilingual Qwen3-ASR 0.6B INT8 (includes Malay and English). */
    QWEN3_ASR_0_6B(
        directory = "models/qwen3-asr-0.6B-int8",
        baseUrl = "https://huggingface.co/thieunv-asilla/sherpa-onnx-qwen3-asr-0.6B-int8/resolve/main/",
        kind = ModelKind.QWEN3_ASR,
        files = listOf(
            "conv_frontend.onnx",
            "encoder.int8.onnx",
            "decoder.int8.onnx",
            "tokenizer/vocab.json",
            "tokenizer/merges.txt",
            "tokenizer/tokenizer_config.json",
        ),
    ),

    /** Cohere Transcribe 2.0 Nano (450M, INT4), configured for English. */
    COHERE_TRANSCRIBE_NANO_EN(
        directory = "models/cohere-transcribe-2.0-nano-int4",
        baseUrl = "https://huggingface.co/Sporer/sherpa-onnx-cohere-transcribe-2.0-nano-int4/resolve/main/",
        kind = ModelKind.COHERE_TRANSCRIBE,
        files = listOf(
            "encoder.onnx",
            "encoder.onnx.data",
            "decoder.onnx",
            "decoder.onnx.data",
            "tokens.txt",
        ),
    ),

    /** 320 ms streaming export, WER 13.8. Used by live dictation. */
    STREAMING_320(
        directory = "models/tiny-ms-streaming-320ms",
        baseUrl = "https://huggingface.co/Scicom-intl/Tiny-Malaysian-STT-Transducer/resolve/main/streaming/320ms/",
        kind = ModelKind.ZIPFORMER_TRANSDUCER,
        files = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
    ),
    ;

    fun dir(context: Context): File = File(context.filesDir, directory)

    companion object {
        private const val KEY_OFFLINE_MODEL = "offline_model"

        val pushToTalkOptions: List<ModelVariant> =
            listOf(OFFLINE_V6, MOONSHINE_TINY_EN, COHERE_TRANSCRIBE_NANO_EN, QWEN3_ASR_0_6B)

        fun readOffline(context: Context): ModelVariant {
            val stored = context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
                .getString(KEY_OFFLINE_MODEL, null)
            return pushToTalkOptions.firstOrNull { it.name == stored } ?: OFFLINE_V6
        }

        fun writeOffline(context: Context, variant: ModelVariant) {
            val chosen = if (variant in pushToTalkOptions) variant else OFFLINE_V6
            context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_OFFLINE_MODEL, chosen.name)
                .apply()
        }
    }
}

/** How the microphone key turns speech into text. */
enum class DictationMode(val model: ModelVariant) {
    /** Hold the key, speak, release: decode the whole clip with the chosen offline model. */
    PUSH_TO_TALK(ModelVariant.OFFLINE_V6),

    /** Tap to start and stop: show words from the streaming recogniser as you speak. */
    LIVE(ModelVariant.STREAMING_320),
    ;

    fun modelFor(context: Context): ModelVariant = when (this) {
        PUSH_TO_TALK -> ModelVariant.readOffline(context)
        LIVE -> ModelVariant.STREAMING_320
    }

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
