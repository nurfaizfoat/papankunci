package com.nurfaizfoat.scicomkeyboard

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Launcher activity: microphone permission, one-time model download and the
 * punctuation option. Kept framework-only so the app needs no support library.
 */
class SettingsActivity : Activity() {

    private lateinit var permissionStatus: TextView
    private lateinit var permissionButton: Button
    private lateinit var modelStatus: TextView
    private lateinit var modelButton: Button
    private lateinit var modelProgress: ProgressBar
    private lateinit var keepPunctuation: Switch

    private val store by lazy { ModelStore(this) }
    private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        permissionStatus = findViewById(R.id.permission_status)
        permissionButton = findViewById(R.id.permission_button)
        modelStatus = findViewById(R.id.model_status)
        modelButton = findViewById(R.id.model_button)
        modelProgress = findViewById(R.id.model_progress)
        keepPunctuation = findViewById(R.id.keep_punctuation)

        permissionButton.setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        }
        modelButton.setOnClickListener { downloadModel() }

        val prefs = getSharedPreferences(ScicomImeService.PREFS, MODE_PRIVATE)
        keepPunctuation.isChecked = prefs.getBoolean(ScicomImeService.KEY_KEEP_PUNCTUATION, true)
        keepPunctuation.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(ScicomImeService.KEY_KEEP_PUNCTUATION, checked).apply()
        }
    }

    override fun onResume() {
        super.onResume()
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
        permissionButton.visibility = if (granted) View.GONE else View.VISIBLE

        if (!downloading) {
            modelStatus.text = getString(
                if (store.isReady()) R.string.model_status_ready else R.string.model_status_missing,
            )
            modelButton.visibility = if (store.isReady()) View.GONE else View.VISIBLE
        }
    }

    private fun downloadModel() {
        if (downloading) return
        downloading = true
        modelButton.isEnabled = false
        modelProgress.visibility = View.VISIBLE
        modelProgress.progress = 0

        Thread {
            try {
                store.download { percent ->
                    runOnUiThread { modelProgress.progress = percent }
                }
                runOnUiThread {
                    downloading = false
                    modelProgress.visibility = View.GONE
                    refresh()
                    toast(getString(R.string.model_ready))
                }
            } catch (error: Exception) {
                runOnUiThread {
                    downloading = false
                    modelProgress.visibility = View.GONE
                    modelButton.isEnabled = true
                    modelStatus.text = getString(R.string.model_failed)
                    toast(getString(R.string.model_download_failed))
                }
            }
        }.start()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_MIC = 1001
    }
}
