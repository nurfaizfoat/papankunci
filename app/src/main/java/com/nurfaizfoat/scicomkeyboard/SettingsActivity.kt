package com.nurfaizfoat.scicomkeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Launcher activity: microphone permission, dictation mode, one-time model
 * download and the punctuation option. Kept framework-only so the app needs no
 * support library.
 */
class SettingsActivity : Activity() {

    private lateinit var permissionStatus: TextView
    private lateinit var permissionButton: Button
    private lateinit var permissionDot: View
    private lateinit var modeGroup: RadioGroup
    private lateinit var modeHint: TextView
    private lateinit var modelStatus: TextView
    private lateinit var modelButton: Button
    private lateinit var modelDot: View
    private lateinit var modelProgress: ProgressBar
    private lateinit var keepPunctuation: Switch
    private lateinit var keyboardSettings: Button
    private lateinit var keyboardPreview: KeyboardView

    private var mode = DictationMode.PUSH_TO_TALK
    private var downloading = false

    private fun store(): ModelStore = ModelStore(this, mode.model)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        permissionStatus = findViewById(R.id.permission_status)
        permissionButton = findViewById(R.id.permission_button)
        permissionDot = findViewById(R.id.permission_dot)
        modeGroup = findViewById(R.id.mode_group)
        modeHint = findViewById(R.id.mode_hint)
        modelStatus = findViewById(R.id.model_status)
        modelButton = findViewById(R.id.model_button)
        modelDot = findViewById(R.id.model_dot)
        modelProgress = findViewById(R.id.model_progress)
        keepPunctuation = findViewById(R.id.keep_punctuation)
        keyboardSettings = findViewById(R.id.keyboard_settings)
        keyboardPreview = findViewById(R.id.keyboard_preview)

        // A non-interactive miniature of the real keyboard, so the theme is visible here.
        keyboardPreview.isEnabled = false

        permissionButton.setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        }
        modelButton.setOnClickListener { downloadModel() }
        keyboardSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            mode = if (checkedId == R.id.mode_push_to_talk) {
                DictationMode.PUSH_TO_TALK
            } else {
                DictationMode.LIVE
            }
            DictationMode.write(this, mode)
            refresh()
        }

        val prefs = getSharedPreferences(ScicomImeService.PREFS, MODE_PRIVATE)
        keepPunctuation.isChecked = prefs.getBoolean(ScicomImeService.KEY_KEEP_PUNCTUATION, true)
        keepPunctuation.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(ScicomImeService.KEY_KEEP_PUNCTUATION, checked).apply()
        }
    }

    override fun onResume() {
        super.onResume()
        mode = DictationMode.read(this)
        val checked = if (mode == DictationMode.PUSH_TO_TALK) R.id.mode_push_to_talk else R.id.mode_live
        if (modeGroup.checkedRadioButtonId != checked) modeGroup.check(checked)
        refresh()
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
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        permissionStatus.text = getString(
            if (granted) R.string.permission_status_granted else R.string.permission_status_missing,
        )
        permissionStatus.setTextColor(getColor(if (granted) R.color.brand else R.color.attention))
        permissionDot.backgroundTintList = ColorStateList.valueOf(
            getColor(if (granted) R.color.brand else R.color.attention),
        )
        permissionButton.visibility = if (granted) View.GONE else View.VISIBLE

        modeHint.text = getString(
            if (mode == DictationMode.PUSH_TO_TALK) {
                R.string.mode_push_to_talk_summary
            } else {
                R.string.mode_live_summary
            },
        )
        keyboardPreview.holdToTalk = mode == DictationMode.PUSH_TO_TALK

        if (!downloading) {
            val ready = store().isReady()
            modelStatus.text = getString(
                if (ready) R.string.model_status_ready else R.string.model_status_missing,
            )
            modelStatus.setTextColor(getColor(if (ready) R.color.brand else R.color.text_muted))
            modelDot.backgroundTintList = ColorStateList.valueOf(
                getColor(if (ready) R.color.brand else R.color.text_muted),
            )
            modelButton.visibility = if (ready) View.GONE else View.VISIBLE
        }
    }

    private fun downloadModel() {
        if (downloading) return
        downloading = true
        val downloadStore = store()
        setModeControlsEnabled(false)
        modelButton.isEnabled = false
        modelProgress.visibility = View.VISIBLE
        modelProgress.progress = 0

        Thread {
            try {
                downloadStore.download { percent ->
                    runOnUiThread { modelProgress.progress = percent }
                }
                runOnUiThread {
                    downloading = false
                    setModeControlsEnabled(true)
                    modelButton.isEnabled = true
                    modelProgress.visibility = View.GONE
                    refresh()
                    toast(getString(R.string.model_ready))
                }
            } catch (error: Exception) {
                runOnUiThread {
                    downloading = false
                    setModeControlsEnabled(true)
                    modelButton.isEnabled = true
                    modelProgress.visibility = View.GONE
                    modelStatus.text = getString(R.string.model_failed)
                    modelStatus.setTextColor(getColor(R.color.record))
                    modelDot.backgroundTintList = ColorStateList.valueOf(getColor(R.color.record))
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

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_MIC = 1001
    }
}
