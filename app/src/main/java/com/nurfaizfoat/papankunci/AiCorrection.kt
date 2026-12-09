package com.nurfaizfoat.papankunci

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** How the rewrite should sound. Stored by name. */
enum class WritingStyle(val labelRes: Int, val promptHint: String) {
    NATURAL(R.string.ai_style_natural, "natural and conversational, close to how the user wrote it"),
    FORMAL(R.string.ai_style_formal, "polite and formal, suitable for work emails"),
    CASUAL(R.string.ai_style_casual, "relaxed and friendly, suitable for chat messages"),
}

/**
 * Settings for the optional OpenAI sentence polish.
 *
 * The API key lives in its own preferences file, which backup and device
 * transfer exclude, so it never leaves the phone except in the HTTPS request
 * the user asks for.
 */
object AiPrefs {
    private const val SECRETS = "papankunci_secrets"
    private const val KEY_API_KEY = "openai_api_key"
    private const val KEY_AUTO = "ai_auto_polish"
    private const val KEY_STYLE = "ai_writing_style"

    fun apiKey(context: Context): String =
        secrets(context).getString(KEY_API_KEY, null).orEmpty()

    fun setApiKey(context: Context, key: String) {
        val cleaned = key.trim()
        secrets(context).edit().apply {
            if (cleaned.isEmpty()) remove(KEY_API_KEY) else putString(KEY_API_KEY, cleaned)
        }.apply()
    }

    fun hasKey(context: Context): Boolean = apiKey(context).isNotEmpty()

    fun autoPolish(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO, false)

    fun setAutoPolish(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, enabled).apply()
    }

    fun style(context: Context): WritingStyle {
        val stored = prefs(context).getString(KEY_STYLE, null)
        return WritingStyle.entries.firstOrNull { it.name == stored } ?: WritingStyle.NATURAL
    }

    fun setStyle(context: Context, style: WritingStyle) {
        prefs(context).edit().putString(KEY_STYLE, style.name).apply()
    }

    /** "sk-proj-••••••••4k9A": enough to recognise the key, never enough to use it. */
    fun mask(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length <= 8) return "•".repeat(trimmed.length)
        val dash = trimmed.indexOf('-', startIndex = 3)
        val prefixEnd = if (dash in 1..8) dash + 1 else 3
        return trimmed.take(prefixEnd) + "•".repeat(8) + trimmed.takeLast(4)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)

    private fun secrets(context: Context) =
        context.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)
}

/** Why a polish request failed, mapped to a short message for a toast. */
class AiCorrectionException(val messageRes: Int, cause: Throwable? = null) : Exception(cause)

/**
 * Rewrites text with OpenAI's chat completions API. Blocking: call it off the
 * main thread. Uses only framework classes so the APK gains no dependencies.
 */
object AiCorrection {

    const val MODEL = "gpt-4o-mini"
    private const val ENDPOINT = "https://api.openai.com/v1/chat/completions"
    private const val TIMEOUT_MS = 20_000

    /** Longest input sent in one request; dictation bursts are far shorter. */
    const val MAX_INPUT_CHARS = 2_000

    fun systemPrompt(style: WritingStyle): String =
        "You polish text typed or dictated on a Malaysian phone keyboard. " +
            "Fix grammar, spelling, punctuation, capitalisation and sentence flow. " +
            "Keep the user's language exactly as written: Malay stays Malay, English " +
            "stays English, and mixed Malay-English (Manglish/rojak) stays mixed. " +
            "Never translate. Keep names, numbers, meaning and intent. " +
            "Tone: ${style.promptHint}. " +
            "Reply with only the rewritten text, with no quotes, notes or explanations."

    fun polish(apiKey: String, text: String, style: WritingStyle): String {
        val input = text.trim()
        if (input.isEmpty()) return ""
        val body = JSONObject()
            .put("model", MODEL)
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt(style)))
                    .put(JSONObject().put("role", "user").put("content", input.take(MAX_INPUT_CHARS))),
            )
            .toString()

        val connection = try {
            (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        } catch (error: IOException) {
            throw AiCorrectionException(R.string.ai_error_network, error)
        }

        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw AiCorrectionException(errorFor(code))
            val content = JSONObject(response)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            return cleanReply(content)
        } catch (error: AiCorrectionException) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw AiCorrectionException(R.string.ai_error_timeout, error)
        } catch (error: UnknownHostException) {
            throw AiCorrectionException(R.string.ai_error_network, error)
        } catch (error: IOException) {
            throw AiCorrectionException(R.string.ai_error_network, error)
        } catch (error: Exception) {
            throw AiCorrectionException(R.string.ai_error_generic, error)
        } finally {
            connection.disconnect()
        }
    }

    fun errorFor(code: Int): Int = when (code) {
        401, 403 -> R.string.ai_error_key
        429 -> R.string.ai_error_quota
        in 500..599 -> R.string.ai_error_server
        else -> R.string.ai_error_generic
    }

    /** Models sometimes wrap the answer in quotes or a code fence; drop them. */
    fun cleanReply(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```").substringAfter('\n', text).removeSuffix("```").trim()
        }
        val pairs = listOf('"' to '"', '“' to '”', '\'' to '\'')
        for ((open, close) in pairs) {
            if (text.length >= 2 && text.first() == open && text.last() == close &&
                text.count { it == open || it == close } == 2
            ) {
                text = text.substring(1, text.length - 1).trim()
            }
        }
        return text
    }
}
