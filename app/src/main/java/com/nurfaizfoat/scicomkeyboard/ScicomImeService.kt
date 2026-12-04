package com.nurfaizfoat.scicomkeyboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import com.k2fsa.sherpa.onnx.OnlineStream

/**
 * The input method: a hand-drawn keyboard plus a microphone key that streams
 * Malay/English speech straight into the composing text of the focused field.
 */
class ScicomImeService : InputMethodService(), KeyboardView.Listener {

    private lateinit var keyboard: KeyboardView
    private val mainHandler = Handler(Looper.getMainLooper())

    private var asr: ScicomAsr? = null

    /** Bumped on every start/stop so stale background posts are dropped. */
    @Volatile
    private var session = 0

    @Volatile
    private var recording = false
    private var shiftOn = false

    override fun onCreateInputView(): View {
        keyboard = KeyboardView(this).also { it.listener = this }
        return keyboard
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        warmUp()
    }

    override fun onFinishInput() {
        stopDictation()
        super.onFinishInput()
    }

    override fun onDestroy() {
        stopDictation()
        asr?.close()
        asr = null
        super.onDestroy()
    }

    // --- keys -------------------------------------------------------------

    override fun onKey(key: KeyboardView.Key) {
        val connection = currentInputConnection
        when (key.type) {
            KeyboardView.KeyType.LETTER -> {
                val text = if (shiftOn) key.label.uppercase() else key.label
                connection?.commitText(text, 1)
                if (shiftOn) {
                    shiftOn = false
                    keyboard.shift = false
                }
            }
            KeyboardView.KeyType.SPACE -> connection?.commitText(" ", 1)
            KeyboardView.KeyType.DEL -> connection?.deleteSurroundingText(1, 0)
            KeyboardView.KeyType.SHIFT -> {
                shiftOn = !shiftOn
                keyboard.shift = shiftOn
            }
            KeyboardView.KeyType.ENTER -> sendEnter()
            KeyboardView.KeyType.MIC -> toggleDictation()
        }
    }

    private fun sendEnter() {
        val connection = currentInputConnection ?: return
        val action = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)
            ?: EditorInfo.IME_ACTION_NONE
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            connection.performEditorAction(action)
        } else {
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    // --- dictation --------------------------------------------------------

    private fun toggleDictation() {
        if (recording) {
            stopDictation()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast(getString(R.string.mic_permission_needed))
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }

        val store = ModelStore(this)
        if (store.isReady()) {
            prepareAndRecord(store)
            return
        }

        toast(getString(R.string.model_downloading))
        val mySession = session
        Thread {
            try {
                store.download { }
                mainHandler.post {
                    if (mySession == session) {
                        toast(getString(R.string.model_ready))
                        prepareAndRecord(store)
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    if (mySession == session) toast(getString(R.string.model_download_failed))
                }
            }
        }.start()
    }

    /** Model loading blocks, so it always happens off the main thread. */
    private fun prepareAndRecord(store: ModelStore) {
        val mySession = session
        Thread {
            try {
                val recognizer = ensureAsr(store)
                mainHandler.post {
                    if (mySession == session) openMic(recognizer, mySession)
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    if (mySession == session) toast("Model gagal dimuatkan: ${error.message}")
                }
            }
        }.start()
    }

    /** Loads the recogniser once, even if warm-up and a tap race each other. */
    private fun ensureAsr(store: ModelStore): ScicomAsr = synchronized(this) {
        asr ?: ScicomAsr(store.dir).also {
            it.init()
            asr = it
        }
    }

    private fun openMic(recognizer: ScicomAsr, mySession: Int) {
        if (recording) return
        // Re-checked here: the permission can be revoked while the model loads.
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast(getString(R.string.mic_permission_needed))
            return
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            ScicomAsr.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            toast("Audio input not available")
            return
        }
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            ScicomAsr.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuffer * 2,
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            toast("Microphone could not be opened")
            return
        }

        val keepPunctuation = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_PUNCTUATION, true)

        recording = true
        if (::keyboard.isInitialized) keyboard.recording = true
        toast(getString(R.string.listening))

        record.startRecording()
        Thread { runLoop(record, recognizer, keepPunctuation, mySession) }.start()
    }

    /** Reads the microphone and pushes partials to the composing text. */
    private fun runLoop(record: AudioRecord, recognizer: ScicomAsr, keepPunctuation: Boolean, mySession: Int) {
        var stream: OnlineStream? = null
        try {
            stream = recognizer.createStream()
            val buffer = ShortArray(ScicomAsr.SAMPLE_RATE / 10) // 100 ms
            var lastPartial = ""
            while (recording && mySession == session) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val samples = FloatArray(read) { buffer[it] / 32768f }
                recognizer.accept(stream, samples)
                recognizer.decodeReady(stream)
                val partial = TextPolicy.finalize(recognizer.text(stream), keepPunctuation)
                if (partial != lastPartial) {
                    lastPartial = partial
                    mainHandler.post { if (mySession == session) showPartial(partial) }
                }
            }
            if (mySession != session) return
            // Flush the model's look-ahead so the last words are decoded too.
            recognizer.finish(stream)
            val final = TextPolicy.finalize(recognizer.text(stream), keepPunctuation)
            mainHandler.post { if (mySession == session) commitFinal(final) }
        } catch (error: Throwable) {
            mainHandler.post {
                if (mySession == session) toast("Dictation failed: ${error.message}")
            }
        } finally {
            stream?.let { recognizer.release(it) }
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun showPartial(text: String) {
        if (!recording) return
        currentInputConnection?.setComposingText(text, 1)
    }

    private fun commitFinal(text: String) {
        val connection = currentInputConnection ?: return
        connection.setComposingText("", 0)
        if (text.isNotEmpty()) connection.commitText(text, 1)
    }

    /** Stops capture; the recording thread owns the AudioRecord and releases it. */
    private fun stopDictation() {
        session++
        if (!recording) return
        recording = false
        if (::keyboard.isInitialized) keyboard.recording = false
        toast(getString(R.string.stopped))
    }

    /** Loads the model ahead of the first microphone tap. */
    private fun warmUp() {
        if (asr != null) return
        val store = ModelStore(this)
        if (!store.isReady()) return
        Thread {
            runCatching { ensureAsr(store) }
        }.start()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val PREFS = "scicom"
        const val KEY_KEEP_PUNCTUATION = "keep_punctuation"
    }
}
