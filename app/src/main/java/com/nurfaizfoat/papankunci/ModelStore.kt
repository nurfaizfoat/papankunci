package com.nurfaizfoat.papankunci

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Finds (or downloads on first use) one set of Tiny Malaysian transducer files.
 *
 * The ~50 MB of ONNX weights live in the app's files directory instead of the
 * APK, so the install stays small and the model can be refreshed independently.
 * Each [ModelVariant] gets its own directory, so switching dictation modes does
 * not throw away weights that were already downloaded.
 */
class ModelStore(
    private val context: Context,
    val variant: ModelVariant = ModelVariant.OFFLINE_V6,
) {

    companion object {
        private const val MIN_ONNX_BYTES = 1024L
        private const val MIN_TOKENS_BYTES = 100L
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
    }

    val dir: File
        get() = variant.dir(context)

    fun isReady(): Boolean = variant.files.all { name ->
        val file = File(dir, name)
        val minimum =
            if (name.endsWith(".onnx") || name.endsWith(".onnx.data")) MIN_ONNX_BYTES
            else MIN_TOKENS_BYTES
        file.isFile && file.length() >= minimum
    }

    /**
     * Blocking download of every model file. Call from a background thread;
     * [onProgress] reports whole percentages from 0 to 100.
     */
    fun download(onProgress: (Int) -> Unit) {
        dir.mkdirs()
        val files = variant.files
        var completed = 0
        for (name in files) {
            val target = File(dir, name)
            if (target.isFile && target.length() > 0) {
                completed++
                onProgress(completed * 100 / files.size)
                continue
            }
            fetch(name, target, completed, onProgress)
            completed++
        }
        if (!isReady()) throw IOException("Model files incomplete in ${dir.absolutePath}")
    }

    private fun fetch(name: String, target: File, completed: Int, onProgress: (Int) -> Unit) {
        val part = File(dir, "$name.part")
        part.parentFile?.mkdirs()
        target.parentFile?.mkdirs()
        if (part.exists()) part.delete()

        val connection = (URL(variant.baseUrl + name).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "papankunci/0.1")
            if (variant.requiresHfToken) {
                val token = HuggingFacePrefs.token(context)
                if (token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
            }
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code while fetching $name")
            val expected = connection.contentLength.toLong()
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (expected > 0) {
                            val filePercent = (written * 100 / expected).toInt().coerceAtMost(100)
                            val overall = (completed * 100 + filePercent) / variant.files.size
                            if (overall != lastPercent) {
                                lastPercent = overall
                                onProgress(overall)
                            }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }

        if (target.exists() && !target.delete()) throw IOException("Cannot replace $name")
        if (!part.renameTo(target)) throw IOException("Cannot move $name into place")
    }
}
