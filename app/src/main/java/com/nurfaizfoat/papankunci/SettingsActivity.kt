package com.nurfaizfoat.papankunci

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Outline
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Launcher activity: keyboard status/switch, microphone permission, dictation
 * mode, one-time model download and the punctuation option. Kept framework-only
 * so the app needs no support library.
 */
class SettingsActivity : Activity() {

    private lateinit var keyboardRow: View
    private lateinit var keyboardSummary: TextView
    private lateinit var permissionRow: View
    private lateinit var permissionSummary: TextView
    private lateinit var permissionChevron: View
    private lateinit var modeGroup: RadioGroup
    private lateinit var modePushToTalk: RadioButton
    private lateinit var modeLive: RadioButton
    private lateinit var modelSummary: TextView
    private lateinit var modelDownload: Button
    private lateinit var modelProgress: ProgressBar
    private lateinit var punctuationRow: View
    private lateinit var keepPunctuation: Switch
    private lateinit var keyboardPreview: KeyboardView
    private lateinit var personalWordsList: LinearLayout
    private lateinit var personalWordsAddRow: View

    private var mode = DictationMode.PUSH_TO_TALK
    private var downloading = false
    private var keyboardEnabled = false
    private var keyboardActive = false

    private fun store(): ModelStore = ModelStore(this, mode.model)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        keyboardRow = findViewById(R.id.keyboard_row)
        keyboardSummary = findViewById(R.id.keyboard_summary)
        permissionRow = findViewById(R.id.permission_row)
        permissionSummary = findViewById(R.id.permission_summary)
        permissionChevron = findViewById(R.id.permission_chevron)
        modeGroup = findViewById(R.id.mode_group)
        modePushToTalk = findViewById(R.id.mode_push_to_talk)
        modeLive = findViewById(R.id.mode_live)
        modelSummary = findViewById(R.id.model_summary)
        modelDownload = findViewById(R.id.model_download)
        modelProgress = findViewById(R.id.model_progress)
        punctuationRow = findViewById(R.id.punctuation_row)
        keepPunctuation = findViewById(R.id.keep_punctuation)
        keyboardPreview = findViewById(R.id.keyboard_preview)
        personalWordsList = findViewById(R.id.personal_words_list)
        personalWordsAddRow = findViewById(R.id.personal_words_add_row)

        val appIcon = findViewById<View>(R.id.app_icon)
        appIcon.clipToOutline = true
        appIcon.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(
                    0,
                    0,
                    view.width,
                    view.height,
                    12f * resources.displayMetrics.density,
                )
            }
        }

        // A non-interactive miniature of the real keyboard, so the theme is visible here.
        keyboardPreview.isEnabled = false
        modePushToTalk.text = modeLabel(
            getString(R.string.mode_push_to_talk),
            getString(R.string.mode_push_to_talk_summary),
        )
        modeLive.text = modeLabel(
            getString(R.string.mode_live),
            getString(R.string.mode_live_summary),
        )

        keyboardRow.setOnClickListener { onKeyboardRow() }
        permissionRow.setOnClickListener {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            }
        }
        modelDownload.setOnClickListener { downloadModel() }
        punctuationRow.setOnClickListener { keepPunctuation.toggle() }
        personalWordsAddRow.setOnClickListener { showAddWord() }
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            mode = if (checkedId == R.id.mode_push_to_talk) {
                DictationMode.PUSH_TO_TALK
            } else {
                DictationMode.LIVE
            }
            DictationMode.write(this, mode)
            refresh()
        }

        val prefs = getSharedPreferences(PapankunciImeService.PREFS, MODE_PRIVATE)
        keepPunctuation.isChecked = prefs.getBoolean(PapankunciImeService.KEY_KEEP_PUNCTUATION, true)
        keepPunctuation.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(PapankunciImeService.KEY_KEEP_PUNCTUATION, checked).apply()
        }
    }

    override fun onResume() {
        super.onResume()
        mode = DictationMode.read(this)
        val checked = if (mode == DictationMode.PUSH_TO_TALK) R.id.mode_push_to_talk else R.id.mode_live
        if (modeGroup.checkedRadioButtonId != checked) modeGroup.check(checked)
        refresh()
        refreshPersonalWords()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::keyboardSummary.isInitialized) refreshKeyboard()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC) refresh()
    }

    private fun refresh() {
        refreshKeyboard()

        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        permissionSummary.text = getString(
            if (granted) R.string.permission_summary_allowed else R.string.permission_summary_missing,
        )
        permissionSummary.setTextColor(getColor(R.color.text_muted))
        permissionChevron.visibility = if (granted) View.GONE else View.VISIBLE
        permissionRow.isClickable = !granted
        permissionRow.isFocusable = !granted

        keyboardPreview.holdToTalk = mode == DictationMode.PUSH_TO_TALK

        if (!downloading) refreshModel()
    }

    private fun refreshKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        keyboardEnabled = runCatching {
            imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        }.getOrDefault(false)
        val current = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )?.startsWith(packageName) == true
        keyboardActive = keyboardEnabled && current
        keyboardSummary.text = getString(
            when {
                keyboardActive -> R.string.keyboard_summary_active
                keyboardEnabled -> R.string.keyboard_summary_enabled
                else -> R.string.keyboard_summary_off
            },
        )
        keyboardSummary.setTextColor(getColor(R.color.text_muted))
    }

    private fun refreshModel() {
        val ready = store().isReady()
        if (ready) {
            modelSummary.text = getString(
                R.string.model_summary_ready,
                getString(R.string.model_name),
                getString(R.string.model_v6),
                getString(R.string.model_status_ready),
            )
        } else {
            modelSummary.text = getString(R.string.model_summary_missing)
        }
        modelSummary.setTextColor(getColor(R.color.text_muted))
        modelDownload.visibility = if (ready) View.GONE else View.VISIBLE
        modelDownload.isEnabled = true
    }

    private fun onKeyboardRow() {
        if (keyboardActive || !keyboardEnabled) {
            openKeyboardSettings()
            return
        }
        val imm = getSystemService(InputMethodManager::class.java)
        if (imm == null) {
            openKeyboardSettings()
        } else {
            runCatching { imm.showInputMethodPicker() }
                .onFailure { openKeyboardSettings() }
        }
    }

    private fun openKeyboardSettings() {
        startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    }

    private fun downloadModel() {
        if (downloading) return
        downloading = true
        val downloadStore = store()
        setModeControlsEnabled(false)
        modelDownload.visibility = View.GONE
        modelProgress.visibility = View.VISIBLE
        modelProgress.progress = 0
        modelSummary.text = getString(R.string.model_summary_downloading)
        modelSummary.setTextColor(getColor(R.color.text_muted))

        Thread {
            try {
                downloadStore.download { percent ->
                    runOnUiThread { modelProgress.progress = percent }
                }
                runOnUiThread {
                    downloading = false
                    modelProgress.visibility = View.GONE
                    setModeControlsEnabled(true)
                    refresh()
                    toast(getString(R.string.model_ready))
                }
            } catch (error: Exception) {
                runOnUiThread {
                    downloading = false
                    modelProgress.visibility = View.GONE
                    setModeControlsEnabled(true)
                    modelSummary.text = getString(R.string.model_summary_failed)
                    modelSummary.setTextColor(getColor(R.color.record))
                                modelDownload.visibility = View.VISIBLE
                    modelDownload.isEnabled = true
                    toast(getString(R.string.model_download_failed))
                }
            }
        }.start()
    }

    private fun setModeControlsEnabled(enabled: Boolean) {
        for (index in 0 until modeGroup.childCount) {
            modeGroup.getChildAt(index).isEnabled = enabled
        }
    }

    private fun modeLabel(title: String, summary: String): CharSequence {
        val text = "$title\n$summary"
        val start = title.length + 1
        return SpannableString(text).apply {
            setSpan(
                RelativeSizeSpan(0.82f),
                start,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(
                ForegroundColorSpan(getColor(R.color.text_muted)),
                start,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(
                StyleSpan(Typeface.NORMAL),
                start,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    /** Rebuilds the personal-word rows. Small lists, so plain views beat a RecyclerView. */
    private fun refreshPersonalWords() {
        val words = PersonalWords.read(this)
        personalWordsList.removeAllViews()
        for (word in words) {
            personalWordsList.addView(personalWordRow(word))
            personalWordsList.addView(
                View(this).apply { setBackgroundColor(getColor(R.color.surface_3)) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)),
            )
        }
    }

    private fun personalWordRow(word: PersonalWord): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
        }
        row.addView(
            TextView(this).apply {
                text = getString(R.string.personal_words_pair, word.heard, word.written)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(getColor(R.color.text))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(
            Button(this, null, android.R.attr.borderlessButtonStyle).apply {
                text = "×"
                contentDescription = getString(R.string.personal_words_remove, word.heard)
                setTextColor(getColor(R.color.text_muted))
                setOnClickListener {
                    PersonalWords.remove(this@SettingsActivity, word)
                    refreshPersonalWords()
                }
            },
        )
        return row
    }

    private fun showAddWord() {
        val heard = EditText(this).apply {
            hint = getString(R.string.personal_words_heard)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val written = EditText(this).apply {
            hint = getString(R.string.personal_words_written)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(heard)
            addView(written)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.personal_words_add_title)
            .setView(fields)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        // Keep the dialog open when the fields are empty.
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val from = heard.text.toString().trim()
                val to = written.text.toString().trim()
                if (from.isEmpty() || to.isEmpty()) {
                    toast(getString(R.string.personal_words_missing))
                } else {
                    PersonalWords.put(this, from, to)
                    dialog.dismiss()
                    refreshPersonalWords()
                }
            }
        }
        dialog.show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_MIC = 1001
    }
}
