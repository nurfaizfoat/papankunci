package com.nurfaizfoat.papankunci

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.inputmethodservice.InputMethodService.Insets
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.k2fsa.sherpa.onnx.OnlineStream
import kotlin.math.sqrt

/**
 * The input method: a hand-drawn keyboard plus a microphone key that turns
 * Malay/English speech into text in the focused field.
 *
 * Two dictation modes share the microphone key:
 *  - push-to-talk (default) records while the key is held and decodes the
 *    whole clip with the more accurate v6 weights;
 *  - live keeps the old tap-to-start/tap-to-stop streaming behaviour.
 */
class PapankunciImeService : InputMethodService(), KeyboardView.Listener {

    private lateinit var keyboard: KeyboardView
    private lateinit var inputRoot: FrameLayout
    private val mainHandler = Handler(Looper.getMainLooper())

    private var streamingAsr: StreamingAsr? = null
    private var offlineAsr: OfflineAsr? = null
    private var offlineVariant: ModelVariant? = null

    /** Bumped when a capture starts and when it is cancelled; stale posts are dropped. */
    @Volatile
    private var session = 0

    /** True while an AudioRecord is actually capturing. */
    @Volatile
    private var recording = false

    /** True while a recogniser is loading for a press that has not started yet. */
    @Volatile
    private var starting = false

    /** True between ACTION_DOWN and ACTION_UP on the microphone key. */
    @Volatile
    private var micHeld = false

    private var shiftOn = false
    private var capsLockOn = false

    /** Personal-word rewrites, reloaded whenever an input view starts. */
    @Volatile
    private var personalWords: List<PersonalWord> = emptyList()

    /** Bumped per polish request; stale answers are dropped like dictation posts. */
    private var aiSession = 0
    private var aiState = KeyboardView.AiState.IDLE
    private var aiOriginal = ""
    private var aiSuggestion = ""

    /** The light/dark bit the current keyboard view was built for. */
    private var nightMode = -1

    override fun onCreateInputView(): View {
        nightMode = ThemePrefs.nightMask(this)
        // Match Gboard's IME window: full-screen with a transparent top and the
        // keyboard anchored at the bottom. MIUI's Recents composes a wrapped
        // IME window at the top of the task card; a full-screen one stays put.
        val root = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val height = MeasureSpec.getSize(heightMeasureSpec)
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
                )
            }
        }
        root.isClickable = false
        root.setBackgroundColor(Color.TRANSPARENT)

        keyboard = KeyboardView(ThemePrefs.wrap(this)).also { it.listener = this }
        root.addView(
            keyboard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val navigation = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            root.setPadding(0, 0, 0, navigation)
            insets
        }
        inputRoot = root
        setFullscreenWindow()
        return root
    }

    /** Rebuilds the keyboard when the system or the app's theme toggle changes. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildIfThemeChanged()
    }

    private fun rebuildIfThemeChanged() {
        if (!::keyboard.isInitialized || ThemePrefs.nightMask(this) == nightMode) return
        setInputView(onCreateInputView())
        keyboard.holdToTalk = DictationMode.read(this) == DictationMode.PUSH_TO_TALK
        keyboard.editorAction = EditorAction.from(currentInputEditorInfo?.imeOptions ?: 0)
        keyboard.shift = shiftOn
        keyboard.capsLock = capsLockOn
        keyboard.aiSuggestion = aiSuggestion
        keyboard.aiState = aiState
        VisualizerPrefs.applyTo(this, keyboard)
    }

    private fun setFullscreenWindow() {
        this.window?.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!::keyboard.isInitialized || !::inputRoot.isInitialized) return
        val keyboardTop = if (keyboard.height > 0) {
            keyboard.top
        } else {
            (inputRoot.height - keyboard.measuredHeight).coerceAtLeast(0)
        }
        if (keyboardTop <= 0) return
        outInsets.contentTopInsets = keyboardTop
        outInsets.visibleTopInsets = keyboardTop
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(
            keyboard.left, keyboard.top, keyboard.right, keyboard.bottom,
        )
    }

    /**
     * Raise the keys even when the system reports a hardware keyboard
     * (Chromebooks, tablets, desktop modes). The platform refuses to show an
     * IME in that case; Gboard shows its keys anyway, and this keyboard has no
     * hardware equivalent. The rest of the platform's rules still apply.
     */
    override fun onEvaluateInputViewShown(): Boolean =
        super.onEvaluateInputViewShown() ||
            resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // The theme toggle lives in another process-local activity, so pick up
        // its change here the next time the keyboard opens.
        rebuildIfThemeChanged()
        val mode = DictationMode.read(this)
        if (::keyboard.isInitialized) {
            keyboard.holdToTalk = mode == DictationMode.PUSH_TO_TALK
            keyboard.editorAction = EditorAction.from(info?.imeOptions ?: 0)
            // The view can be recreated while the service keeps its key state.
            keyboard.shift = shiftOn
            keyboard.capsLock = capsLockOn
            keyboard.aiSuggestion = aiSuggestion
            keyboard.aiState = aiState
            VisualizerPrefs.applyTo(this, keyboard)
        }
        personalWords = PersonalWords.read(this)
        warmUp(mode)
    }

    override fun onFinishInput() {
        cancelDictation()
        cancelAi()
        super.onFinishInput()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        cancelDictation()
        cancelAi()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        setFullscreenWindow()
    }

    override fun onDestroy() {
        cancelDictation()
        streamingAsr?.close()
        streamingAsr = null
        offlineAsr?.close()
        offlineAsr = null
        super.onDestroy()
    }

    // --- keys -------------------------------------------------------------

    override fun onKey(key: KeyboardView.Key) {
        val connection = currentInputConnection
        when (key.type) {
            KeyboardView.KeyType.LETTER -> {
                val text = if (shiftOn || capsLockOn) key.label.uppercase() else key.label
                connection?.commitText(text, 1)
                if (shiftOn) {
                    shiftOn = false
                    keyboard.shift = false
                }
            }
            KeyboardView.KeyType.SPACE -> connection?.commitText(" ", 1)
            KeyboardView.KeyType.DEL -> deleteBackward()
            KeyboardView.KeyType.SHIFT -> {
                if (capsLockOn) {
                    capsLockOn = false
                    shiftOn = false
                } else {
                    shiftOn = !shiftOn
                }
                keyboard.shift = shiftOn
                keyboard.capsLock = capsLockOn
            }
            KeyboardView.KeyType.ENTER -> sendEnter()
            // The microphone is driven by onKeyDown/onKeyUp so a hold can be detected.
            KeyboardView.KeyType.MIC -> Unit
            // Page switches and emoji tabs are handled inside KeyboardView; spacers never fire.
            KeyboardView.KeyType.PAGE,
            KeyboardView.KeyType.TAB,
            KeyboardView.KeyType.SPACER,
            -> Unit
        }
    }

    override fun onKeyDown(key: KeyboardView.Key) {
        if (key.type != KeyboardView.KeyType.MIC) return
        micHeld = true
        val mode = DictationMode.read(this)
        if (::keyboard.isInitialized) keyboard.holdToTalk = mode == DictationMode.PUSH_TO_TALK
        if (mode == DictationMode.PUSH_TO_TALK) startPushToTalk()
    }

    override fun onKeyUp(key: KeyboardView.Key) {
        if (key.type != KeyboardView.KeyType.MIC) return
        if (!micHeld) return
        micHeld = false
        when (DictationMode.read(this)) {
            DictationMode.PUSH_TO_TALK -> stopPushToTalk()
            DictationMode.LIVE -> toggleLive()
        }
    }

    /**
     * TalkBack cannot hold a key, so an accessibility click starts and stops
     * push-to-talk instead of requiring the finger-down/finger-up pair.
     */
    override fun onMicClick() {
        val mode = DictationMode.read(this)
        if (::keyboard.isInitialized) keyboard.holdToTalk = mode == DictationMode.PUSH_TO_TALK
        when (mode) {
            DictationMode.PUSH_TO_TALK -> when {
                recording -> {
                    stopPushToTalk()
                    micHeld = false
                }
                starting -> {
                    // Clicked again while the model was loading: abandon the press.
                    starting = false
                    micHeld = false
                    session++
                }
                else -> {
                    micHeld = true
                    startPushToTalk()
                }
            }
            DictationMode.LIVE -> toggleLive()
        }
    }

    /**
     * Holding Enter types a literal line break even when the field's action is
     * Send/Search/Go, so a chat box can still start a new line.
     */
    override fun onKeyLongPress(key: KeyboardView.Key) {
        when (key.type) {
            KeyboardView.KeyType.ENTER -> currentInputConnection?.commitText("\n", 1)
            KeyboardView.KeyType.SHIFT -> {
                capsLockOn = true
                shiftOn = false
                keyboard.shift = false
                keyboard.capsLock = true
            }
            else -> Unit
        }
    }

    /**
     * deleteSurroundingText() deliberately ignores the current selection, so a
     * field with text selected would keep it on Backspace. Replace the selection
     * with nothing instead, and only fall back to deleting one character when
     * there is no selection.
     */
    private fun deleteBackward() {
        val connection = currentInputConnection ?: return
        val selected = connection.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            connection.commitText("", 1)
        } else {
            connection.deleteSurroundingText(1, 0)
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

    // --- push-to-talk -----------------------------------------------------

    private fun startPushToTalk() {
        if (recording || starting) return
        if (!hasMicPermission()) {
            promptForMic()
            return
        }
        val mode = DictationMode.PUSH_TO_TALK
        val store = ModelStore(this, mode.modelFor(this))
        if (!store.isReady()) {
            downloadModel(store)
            return
        }

        starting = true
        val mySession = ++session
        Thread {
            try {
                val recognizer = ensureOffline(store)
                mainHandler.post {
                    if (mySession != session || !micHeld) return@post
                    starting = false
                    val record = openRecorder() ?: run {
                        starting = false
                        return@post
                    }
                    val keepPunctuation = keepPunctuation()
                    recording = true
                    if (::keyboard.isInitialized) keyboard.recording = true
                    toast(getString(R.string.listening))
                    Thread {
                        runPushToTalk(record, recognizer, keepPunctuation, mySession)
                    }.start()
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    if (mySession == session) {
                        starting = false
                        toast("Model gagal dimuatkan: ${error.message}")
                    }
                }
            }
        }.start()
    }

    /** Stops the capture; the recording thread decodes and commits the text. */
    private fun stopPushToTalk() {
        if (recording) {
            recording = false
            if (::keyboard.isInitialized) keyboard.recording = false
        } else if (starting) {
            // Released before the recogniser was ready: abandon this press.
            starting = false
            session++
        }
    }

    /**
     * Captures until the key is released (or the 30 s model limit), then decodes
     * the whole utterance and inserts it in one commit.
     */
    private fun runPushToTalk(
        record: AudioRecord,
        recognizer: OfflineAsr,
        keepPunctuation: Boolean,
        mySession: Int,
    ) {
        val chunks = ArrayList<ShortArray>()
        var total = 0
        val limit = StreamingAsr.SAMPLE_RATE * MAX_PTT_SECONDS
        try {
            record.startRecording()
            val buffer = ShortArray(StreamingAsr.SAMPLE_RATE / 10) // 100 ms
            while (recording && mySession == session && total < limit) {
                val read = record.read(buffer, 0, minOf(buffer.size, limit - total))
                if (read <= 0) continue
                chunks += buffer.copyOf(read)
                total += read
                postLevel(buffer, read, mySession)
            }
        } catch (error: Throwable) {
            mainHandler.post {
                if (mySession == session) toast("Dictation failed: ${error.message}")
            }
        } finally {
            if (mySession == session) recording = false
            mainHandler.post {
                if (mySession == session && ::keyboard.isInitialized) keyboard.recording = false
            }
            runCatching { record.stop() }
            record.release()
        }
        if (mySession != session) return
        if (total == 0) {
            mainHandler.post { if (mySession == session) toast(getString(R.string.nothing_recorded)) }
            return
        }

        mainHandler.post {
            if (mySession == session) {
                toast(getString(if (total >= limit) R.string.transcribing_limit else R.string.transcribing))
            }
        }
        val samples = FloatArray(total)
        var offset = 0
        for (chunk in chunks) {
            for (sample in chunk) samples[offset++] = sample / 32768f
        }
        val text = try {
            TextPolicy.finalize(recognizer.transcribe(samples), keepPunctuation)
        } catch (error: Throwable) {
            mainHandler.post {
                if (mySession == session) toast("Dictation failed: ${error.message}")
            }
            return
        }
        mainHandler.post { if (mySession == session) commitFinal(text) }
    }

    // --- live dictation ---------------------------------------------------

    private fun toggleLive() {
        if (recording) {
            stopLive()
            return
        }
        if (starting) {
            starting = false
            session++
            return
        }
        if (!hasMicPermission()) {
            promptForMic()
            return
        }
        val store = ModelStore(this, DictationMode.LIVE.model)
        if (!store.isReady()) {
            downloadModel(store)
            return
        }
        prepareLive(store)
    }

    /** Model loading blocks, so it always happens off the main thread. */
    private fun prepareLive(store: ModelStore) {
        starting = true
        val mySession = ++session
        Thread {
            try {
                val recognizer = ensureStreaming(store)
                mainHandler.post {
                    if (mySession != session || !starting) return@post
                    starting = false
                    openLiveMic(recognizer, mySession)
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    if (mySession == session) {
                        starting = false
                        toast("Model gagal dimuatkan: ${error.message}")
                    }
                }
            }
        }.start()
    }

    private fun openLiveMic(recognizer: StreamingAsr, mySession: Int) {
        if (recording) return
        val record = openRecorder() ?: return
        val keepPunctuation = keepPunctuation()
        val beforeCursor = currentInputConnection?.getTextBeforeCursor(CONTEXT_CHARS, 0)
            ?.toString().orEmpty()
        val stripTrailingPeriod = shouldStripTrailingPeriod(currentInputEditorInfo)
        recording = true
        if (::keyboard.isInitialized) keyboard.recording = true
        toast(getString(R.string.listening))
        Thread {
            runLiveLoop(record, recognizer, keepPunctuation, beforeCursor, stripTrailingPeriod, mySession)
        }.start()
    }

    /** Reads the microphone and pushes partials to the composing text. */
    private fun runLiveLoop(
        record: AudioRecord,
        recognizer: StreamingAsr,
        keepPunctuation: Boolean,
        beforeCursor: String,
        stripTrailingPeriod: Boolean,
        mySession: Int,
    ) {
        var stream: OnlineStream? = null
        try {
            stream = recognizer.createStream()
            record.startRecording()
            val buffer = ShortArray(StreamingAsr.SAMPLE_RATE / 10) // 100 ms
            var lastPartial = ""
            while (recording && mySession == session) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                postLevel(buffer, read, mySession)
                val samples = FloatArray(read) { buffer[it] / 32768f }
                recognizer.accept(stream, samples)
                recognizer.decodeReady(stream)
                val partial = TextPolicy.finalize(recognizer.text(stream), keepPunctuation)
                if (partial != lastPartial) {
                    lastPartial = partial
                    mainHandler.post {
                        if (mySession == session) showPartial(partial, beforeCursor, stripTrailingPeriod)
                    }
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
            if (mySession == session) recording = false
            mainHandler.post {
                if (mySession == session && ::keyboard.isInitialized) keyboard.recording = false
            }
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun stopLive() {
        if (!recording) return
        recording = false
        if (::keyboard.isInitialized) keyboard.recording = false
        toast(getString(R.string.stopped))
    }

    // --- microphone and text ---------------------------------------------

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun promptForMic() {
        toast(getString(R.string.mic_permission_needed))
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Creates a 16 kHz mono recorder, or null (with a toast) on failure. */
    @SuppressLint("MissingPermission") // hasMicPermission() is checked just below.
    private fun openRecorder(): AudioRecord? {
        // Re-checked here: the permission can be revoked while the model loads.
        if (!hasMicPermission()) {
            promptForMic()
            return null
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            StreamingAsr.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            toast("Audio input not available")
            return null
        }
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            StreamingAsr.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuffer * 2,
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            toast("Microphone could not be opened")
            return null
        }
        return record
    }

    private fun keepPunctuation(): Boolean =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_PUNCTUATION, true)

    private fun showPartial(
        text: String,
        beforeCursor: String,
        stripTrailingPeriod: Boolean,
    ) {
        if (!recording) return
        val shaped = shapeForEditor(text, beforeCursor, stripTrailingPeriod)
        currentInputConnection?.setComposingText(shaped, 1)
    }

    /** Sends a smoothed loudness value to the mic key so it can breathe. */
    private fun postLevel(buffer: ShortArray, read: Int, mySession: Int) {
        var sum = 0.0
        for (index in 0 until read) {
            val sample = buffer[index] / 32768.0
            sum += sample * sample
        }
        val rms = sqrt(sum / read).toFloat()
        val level = (rms * 6f).coerceIn(0f, 1f)
        mainHandler.post {
            if (mySession == session && ::keyboard.isInitialized) {
                keyboard.inputLevel = level
            }
        }
    }

    private fun commitFinal(text: String) {
        val connection = currentInputConnection ?: return
        connection.setComposingText("", 0)
        val beforeCursor = connection.getTextBeforeCursor(CONTEXT_CHARS, 0)?.toString().orEmpty()
        val shaped = shapeForEditor(text, beforeCursor, shouldStripTrailingPeriod(currentInputEditorInfo))
        if (shaped.isEmpty()) return
        connection.commitText(shaped, 1)
        // Post-dictation cleanup: only when the user opted in and a key is saved.
        if (aiState == KeyboardView.AiState.IDLE &&
            AiPrefs.autoPolish(this) && AiPrefs.hasKey(this)
        ) {
            startPolish(shaped)
        }
    }

    private fun shapeForEditor(
        text: String,
        beforeCursor: String,
        stripTrailingPeriod: Boolean,
    ): String {
        val adapted = TextPolicy.adaptToContext(text, beforeCursor, stripTrailingPeriod)
        return PersonalWords.rewrite(adapted, personalWords)
    }

    private fun shouldStripTrailingPeriod(info: EditorInfo?): Boolean {
        if (info == null) return false
        val action = EditorAction.from(info.imeOptions)
        if (action == EditorAction.SEARCH || action == EditorAction.GO) return true
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return variation == InputType.TYPE_TEXT_VARIATION_URI ||
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_FILTER
    }

    // --- AI correction -----------------------------------------------------

    override fun onAiCancel() {
        cancelAi()
    }

    override fun onAiApply() {
        if (aiState != KeyboardView.AiState.SUGGESTION) return
        val connection = currentInputConnection ?: return
        val polished = aiSuggestion
        val original = aiOriginal
        // Replace only when the user's text is still right before the cursor;
        // otherwise insert the suggestion at the cursor instead of eating text.
        if (connection.getTextBeforeCursor(original.length, 0)?.toString() == original) {
            connection.deleteSurroundingText(original.length, 0)
        }
        connection.commitText(polished, 1)
        cancelAi()
    }

    override fun onAiDismiss() {
        cancelAi()
    }

    /**
     * Runs one polish request off the main thread. The answer becomes a
     * suggestion first: nothing replaces the user's words until Apply.
     */
    private fun startPolish(original: String) {
        val key = AiPrefs.apiKey(this)
        if (key.isEmpty()) {
            toast(getString(R.string.ai_key_needed))
            return
        }
        val myAi = ++aiSession
        aiOriginal = original
        setAiState(KeyboardView.AiState.POLISHING)
        val style = AiPrefs.style(this)
        Thread {
            try {
                val polished = AiCorrection.polish(key, original, style)
                mainHandler.post {
                    if (myAi != aiSession) return@post
                    if (polished.isBlank() || polished == original) {
                        setAiState(KeyboardView.AiState.IDLE)
                    } else {
                        aiSuggestion = polished
                        setAiState(KeyboardView.AiState.SUGGESTION)
                    }
                }
            } catch (error: AiCorrectionException) {
                mainHandler.post {
                    if (myAi != aiSession) return@post
                    setAiState(KeyboardView.AiState.IDLE)
                    toast(getString(error.messageRes))
                }
            }
        }.start()
    }

    private fun setAiState(state: KeyboardView.AiState) {
        aiState = state
        if (::keyboard.isInitialized) {
            keyboard.aiSuggestion = aiSuggestion
            keyboard.aiState = state
        }
    }

    /** Drops a pending request (its late answer is ignored) and the strip. */
    private fun cancelAi() {
        aiSession++
        aiSuggestion = ""
        aiOriginal = ""
        setAiState(KeyboardView.AiState.IDLE)
    }

    /** Stops any capture and drops the text that has not been committed yet. */
    private fun cancelDictation() {
        session++
        recording = false
        starting = false
        micHeld = false
        if (::keyboard.isInitialized) keyboard.recording = false
    }

    // --- model loading ----------------------------------------------------

    /** Loads the streaming recogniser once, even if warm-up and a tap race. */
    private fun ensureStreaming(store: ModelStore): StreamingAsr = synchronized(this) {
        streamingAsr ?: StreamingAsr(store.dir).also {
            it.init()
            streamingAsr = it
        }
    }

    /** Loads the offline recogniser once per variant, even if warm-up and a hold race. */
    private fun ensureOffline(store: ModelStore): OfflineAsr = synchronized(this) {
        val current = offlineAsr
        if (current != null && offlineVariant == store.variant) return current
        current?.close()
        offlineAsr = null
        offlineVariant = null
        OfflineAsr(store.dir, store.variant).also {
            it.init()
            offlineAsr = it
            offlineVariant = store.variant
        }
    }

    /** Downloads the weights for the selected mode. */
    private fun downloadModel(store: ModelStore) {
        toast(getString(R.string.model_downloading))
        Thread {
            try {
                store.download { }
                mainHandler.post { toast(getString(R.string.model_ready_try_again)) }
            } catch (error: Exception) {
                mainHandler.post { toast(getString(R.string.model_download_failed)) }
            }
        }.start()
    }

    /** Loads the model ahead of the first microphone press. */
    private fun warmUp(mode: DictationMode) {
        val store = ModelStore(this, mode.modelFor(this))
        if (!store.isReady()) return
        Thread {
            runCatching {
                when (mode) {
                    DictationMode.PUSH_TO_TALK ->
                        if (offlineAsr == null || offlineVariant != store.variant) ensureOffline(store)
                    DictationMode.LIVE ->
                        if (streamingAsr == null) ensureStreaming(store)
                }
            }
        }.start()
    }

    @Suppress("DEPRECATION") // Custom toast views are the only way to show the Papankunci mark.
    private fun toast(message: String) {
        val view = LayoutInflater.from(this).inflate(R.layout.toast_papankunci, FrameLayout(this), false)
        view.findViewById<TextView>(R.id.toast_text).text = message
        Toast(this).apply {
            duration = Toast.LENGTH_SHORT
            setView(view)
        }.show()
    }

    companion object {
        const val PREFS = "papankunci"
        const val KEY_KEEP_PUNCTUATION = "keep_punctuation"

        /** v6 is trained on clips of up to about 30 seconds. */
        private const val MAX_PTT_SECONDS = 30

        /** Enough trailing context to see spaces, newlines, and opening quotes. */
        private const val CONTEXT_CHARS = 4
    }
}
