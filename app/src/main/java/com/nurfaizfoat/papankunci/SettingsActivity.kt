package com.nurfaizfoat.papankunci

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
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
    private lateinit var visualizerGroup: RadioGroup
    private lateinit var visualizerDotMatrix: RadioButton
    private lateinit var visualizerWave: RadioButton
    private lateinit var visualizerGlow: RadioButton
    private lateinit var visualizerDotColorRow: View
    private lateinit var visualizerDotColorSwatch: View
    private lateinit var visualizerDotBackgroundRow: View
    private lateinit var visualizerDotBackgroundSwatch: View
    private lateinit var visualizerWaveColorRow: View
    private lateinit var visualizerWaveColorSwatch: View
    private lateinit var visualizerWaveBackgroundRow: View
    private lateinit var visualizerWaveBackgroundSwatch: View
    private lateinit var visualizerGlowColorRows: List<View>
    private lateinit var visualizerGlowColorSwatches: List<View>
    private lateinit var visualizerGlowBackgroundRow: View
    private lateinit var visualizerGlowBackgroundSwatch: View
    private lateinit var visualizerDotColors: View
    private lateinit var visualizerWaveColors: View
    private lateinit var visualizerGlowColors: View
    private lateinit var visualizerColorsHelp: TextView
    private lateinit var modelCardsContainer: LinearLayout
    private lateinit var hfTokenSection: View
    private lateinit var hfTokenRow: View
    private lateinit var hfTokenSummary: TextView
    private lateinit var punctuationRow: View
    private lateinit var keepPunctuation: Switch
    private lateinit var keyboardPreview: KeyboardView
    private lateinit var personalWordsList: LinearLayout
    private lateinit var personalWordsAddRow: View
    private lateinit var aiAutoPolishRow: View
    private lateinit var aiAutoPolish: Switch
    private lateinit var aiApiKeyRow: View
    private lateinit var aiApiKeySummary: TextView
    private lateinit var aiWritingStyleRow: View
    private lateinit var aiWritingStyleSummary: TextView

    private var mode = DictationMode.PUSH_TO_TALK
    private var downloadingVariant: ModelVariant? = null
    private var downloadPercent = 0
    private var failedVariant: ModelVariant? = null
    private var keyboardEnabled = false
    private var keyboardActive = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemePrefs.wrap(newBase))
    }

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
        visualizerGroup = findViewById(R.id.visualizer_group)
        visualizerDotMatrix = findViewById(R.id.visualizer_dot_matrix)
        visualizerWave = findViewById(R.id.visualizer_wave)
        visualizerGlow = findViewById(R.id.visualizer_glow)
        visualizerDotColorRow = findViewById(R.id.visualizer_dot_color_row)
        visualizerDotColorSwatch = findViewById(R.id.visualizer_dot_color_swatch)
        visualizerDotBackgroundRow = findViewById(R.id.visualizer_dot_background_row)
        visualizerDotBackgroundSwatch = findViewById(R.id.visualizer_dot_background_swatch)
        visualizerWaveColorRow = findViewById(R.id.visualizer_wave_color_row)
        visualizerWaveColorSwatch = findViewById(R.id.visualizer_wave_color_swatch)
        visualizerWaveBackgroundRow = findViewById(R.id.visualizer_wave_background_row)
        visualizerWaveBackgroundSwatch = findViewById(R.id.visualizer_wave_background_swatch)
        visualizerGlowColorRows = listOf(
            findViewById(R.id.visualizer_glow_color_0),
            findViewById(R.id.visualizer_glow_color_1),
            findViewById(R.id.visualizer_glow_color_2),
            findViewById(R.id.visualizer_glow_color_3),
        )
        visualizerGlowColorSwatches = listOf(
            findViewById(R.id.visualizer_glow_color_swatch_0),
            findViewById(R.id.visualizer_glow_color_swatch_1),
            findViewById(R.id.visualizer_glow_color_swatch_2),
            findViewById(R.id.visualizer_glow_color_swatch_3),
        )
        visualizerGlowBackgroundRow = findViewById(R.id.visualizer_glow_background_row)
        visualizerGlowBackgroundSwatch = findViewById(R.id.visualizer_glow_background_swatch)
        visualizerDotColors = findViewById(R.id.visualizer_dot_colors)
        visualizerWaveColors = findViewById(R.id.visualizer_wave_colors)
        visualizerGlowColors = findViewById(R.id.visualizer_glow_colors)
        visualizerColorsHelp = findViewById(R.id.visualizer_colors_help)
        modelCardsContainer = findViewById(R.id.model_cards_container)
        hfTokenSection = findViewById(R.id.hf_token_section)
        hfTokenRow = findViewById(R.id.hf_token_row)
        hfTokenSummary = findViewById(R.id.hf_token_summary)
        punctuationRow = findViewById(R.id.punctuation_row)
        keepPunctuation = findViewById(R.id.keep_punctuation)
        keyboardPreview = findViewById(R.id.keyboard_preview)
        personalWordsList = findViewById(R.id.personal_words_list)
        personalWordsAddRow = findViewById(R.id.personal_words_add_row)
        aiAutoPolishRow = findViewById(R.id.ai_auto_polish_row)
        aiAutoPolish = findViewById(R.id.ai_auto_polish)
        aiApiKeyRow = findViewById(R.id.ai_api_key_row)
        aiApiKeySummary = findViewById(R.id.ai_api_key_summary)
        aiWritingStyleRow = findViewById(R.id.ai_writing_style_row)
        aiWritingStyleSummary = findViewById(R.id.ai_writing_style_summary)

        val appIcon = findViewById<View>(R.id.app_icon)
        val themeToggle = findViewById<android.widget.ImageButton>(R.id.theme_toggle)
        val themeMode = ThemePrefs.mode(this)
        themeToggle.setImageResource(
            when (themeMode) {
                ThemeMode.SYSTEM -> R.drawable.ic_theme_system
                ThemeMode.LIGHT -> R.drawable.ic_theme_light
                ThemeMode.DARK -> R.drawable.ic_theme_dark
            },
        )
        themeToggle.contentDescription = getString(
            when (themeMode) {
                ThemeMode.SYSTEM -> R.string.theme_system
                ThemeMode.LIGHT -> R.string.theme_light
                ThemeMode.DARK -> R.string.theme_dark
            },
        )
        // Cycles system -> light -> dark; the activity restarts to restyle itself.
        themeToggle.setOnClickListener {
            ThemePrefs.setMode(this, themeMode.next())
            recreate()
        }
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
        modePushToTalk.text = optionLabel(
            getString(R.string.mode_push_to_talk),
            getString(R.string.mode_push_to_talk_summary),
        )
        modeLive.text = optionLabel(
            getString(R.string.mode_live),
            getString(R.string.mode_live_summary),
        )
        visualizerDotMatrix.text = optionLabel(
            getString(R.string.visualizer_dot_matrix),
            getString(R.string.visualizer_dot_matrix_summary),
        )
        visualizerWave.text = optionLabel(
            getString(R.string.visualizer_wave),
            getString(R.string.visualizer_wave_summary),
        )
        visualizerGlow.text = optionLabel(
            getString(R.string.visualizer_glow),
            getString(R.string.visualizer_glow_summary),
        )

        keyboardRow.setOnClickListener { onKeyboardRow() }
        permissionRow.setOnClickListener {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            }
        }
        punctuationRow.setOnClickListener { keepPunctuation.toggle() }
        hfTokenRow.setOnClickListener { showHfTokenDialog() }
        personalWordsAddRow.setOnClickListener { showAddWord() }
        aiAutoPolishRow.setOnClickListener { aiAutoPolish.toggle() }
        aiApiKeyRow.setOnClickListener { showApiKeyDialog() }
        aiWritingStyleRow.setOnClickListener { showWritingStyleDialog() }
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            mode = if (checkedId == R.id.mode_push_to_talk) {
                DictationMode.PUSH_TO_TALK
            } else {
                DictationMode.LIVE
            }
            DictationMode.write(this, mode)
            refresh()
        }
        visualizerGroup.setOnCheckedChangeListener { _, checkedId ->
            VisualizerPrefs.setStyle(
                this,
                when (checkedId) {
                    R.id.visualizer_wave -> VisualizerStyle.WAVE
                    R.id.visualizer_glow -> VisualizerStyle.GLOW
                    else -> VisualizerStyle.DOT_MATRIX
                },
            )
            refreshVisualizer()
        }
        bindColorRow(
            visualizerDotColorRow,
            R.string.visualizer_dot_color,
            VisualizerStyle.DOT_MATRIX,
            background = false,
        )
        bindColorRow(
            visualizerDotBackgroundRow,
            R.string.visualizer_dot_background,
            VisualizerStyle.DOT_MATRIX,
            background = true,
        )
        bindColorRow(
            visualizerWaveColorRow,
            R.string.visualizer_wave_color,
            VisualizerStyle.WAVE,
            background = false,
        )
        bindColorRow(
            visualizerWaveBackgroundRow,
            R.string.visualizer_wave_background,
            VisualizerStyle.WAVE,
            background = true,
        )
        for (index in visualizerGlowColorRows.indices) {
            bindGlowColorRow(visualizerGlowColorRows[index], index)
        }
        bindColorRow(
            visualizerGlowBackgroundRow,
            R.string.visualizer_glow_background,
            VisualizerStyle.GLOW,
            background = true,
        )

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
        refreshAi()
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
        refreshVisualizer()

        if (downloadingVariant == null) refreshModel()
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
        hfTokenSection.visibility = if (mode == DictationMode.PUSH_TO_TALK) View.VISIBLE else View.GONE
        val hfToken = HuggingFacePrefs.token(this)
        hfTokenSummary.text = if (hfToken.isEmpty()) {
            getString(R.string.hf_token_summary_missing)
        } else {
            getString(R.string.hf_token_summary_set, AiPrefs.mask(hfToken))
        }
        hfTokenSummary.setTextColor(getColor(R.color.text_muted))

        val variants = if (mode == DictationMode.PUSH_TO_TALK) {
            ModelVariant.pushToTalkOptions
        } else {
            listOf(ModelVariant.STREAMING_320)
        }
        val activeVariant = mode.modelFor(this)
        modelCardsContainer.removeAllViews()

        for (variant in variants) {
            val card = layoutInflater.inflate(R.layout.item_model_card, modelCardsContainer, false)
            val selected = variant == activeVariant
            val ready = ModelStore(this, variant).isReady()
            val isDownloading = downloadingVariant == variant
            val isFailed = failedVariant == variant

            card.setBackgroundResource(
                if (selected) R.drawable.bg_model_card_selected else R.drawable.bg_model_card,
            )

            val radio = card.findViewById<android.widget.ImageView>(R.id.card_radio)
            radio.setImageResource(
                if (selected) R.drawable.radio_row_checked else R.drawable.radio_row_unchecked,
            )

            val (titleRes, summaryRes, metaRes) = when (variant) {
                ModelVariant.OFFLINE_V6 -> Triple(
                    R.string.model_scicom_v6,
                    R.string.model_scicom_v6_summary,
                    R.string.model_scicom_v6_meta,
                )
                ModelVariant.MOONSHINE_TINY_EN -> Triple(
                    R.string.model_moonshine_tiny,
                    R.string.model_moonshine_tiny_summary,
                    R.string.model_moonshine_tiny_meta,
                )
                ModelVariant.QWEN3_ASR_0_6B -> Triple(
                    R.string.model_qwen3_asr,
                    R.string.model_qwen3_asr_summary,
                    R.string.model_qwen3_asr_meta,
                )
                ModelVariant.COHERE_TRANSCRIBE_NANO_EN -> Triple(
                    R.string.model_cohere_nano,
                    R.string.model_cohere_nano_summary,
                    R.string.model_cohere_nano_meta,
                )
                ModelVariant.VOXNEXUS_24M_EN -> Triple(
                    R.string.model_voxnexus_24m,
                    R.string.model_voxnexus_24m_summary,
                    R.string.model_voxnexus_24m_meta,
                )
                ModelVariant.STREAMING_320 -> Triple(
                    R.string.model_streaming_title,
                    R.string.model_streaming_summary,
                    R.string.model_streaming_meta,
                )
            }
            card.findViewById<TextView>(R.id.card_title).setText(titleRes)
            card.findViewById<TextView>(R.id.card_summary).setText(summaryRes)

            val metaView = card.findViewById<TextView>(R.id.card_meta)
            val statusView = card.findViewById<TextView>(R.id.card_status)
            val downloadBtn = card.findViewById<TextView>(R.id.card_download)
            val progressBar = card.findViewById<ProgressBar>(R.id.card_progress)

            if (isFailed) {
                metaView.setText(R.string.model_summary_failed)
                metaView.setTextColor(getColor(R.color.record))
            } else {
                metaView.setText(metaRes)
                metaView.setTextColor(getColor(R.color.text_muted))
            }

            when {
                isDownloading -> {
                    statusView.visibility = View.VISIBLE
                    statusView.setBackgroundResource(R.drawable.bg_pill_muted)
                    statusView.text = getString(R.string.model_summary_downloading_pct, downloadPercent)
                    statusView.setTextColor(getColor(R.color.text_muted))
                    downloadBtn.visibility = View.GONE
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = downloadPercent
                }
                ready -> {
                    statusView.visibility = View.VISIBLE
                    statusView.setBackgroundResource(
                        if (selected) R.drawable.bg_pill_brand else R.drawable.bg_pill_muted,
                    )
                    statusView.setText(if (selected) R.string.model_status_active else R.string.model_status_downloaded)
                    statusView.setTextColor(getColor(if (selected) R.color.brand else R.color.text_muted))
                    downloadBtn.visibility = View.GONE
                    progressBar.visibility = View.GONE
                }
                else -> {
                    statusView.visibility = View.GONE
                    downloadBtn.visibility = View.VISIBLE
                    downloadBtn.setText(if (isFailed) R.string.model_retry else R.string.model_download)
                    downloadBtn.isEnabled = downloadingVariant == null
                    downloadBtn.alpha = if (downloadingVariant == null) 1f else 0.45f
                    progressBar.visibility = View.GONE
                }
            }

            if (mode == DictationMode.PUSH_TO_TALK) {
                card.setOnClickListener {
                    if (downloadingVariant == null) {
                        ModelVariant.writeOffline(this, variant)
                        failedVariant = null
                        refreshModel()
                    }
                }
            }
            downloadBtn.setOnClickListener {
                if (mode == DictationMode.PUSH_TO_TALK) {
                    ModelVariant.writeOffline(this, variant)
                }
                downloadModel(variant)
            }

            modelCardsContainer.addView(card)
        }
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

    private fun downloadModel(variant: ModelVariant) {
        if (downloadingVariant != null) return
        if (variant.requiresHfToken && !HuggingFacePrefs.hasToken(this)) {
            toast(getString(R.string.hf_token_needed))
            showHfTokenDialog()
            return
        }
        val downloadStore = ModelStore(this, variant)
        downloadingVariant = variant
        downloadPercent = 0
        failedVariant = null
        setModeControlsEnabled(false)
        refreshModel()

        Thread {
            try {
                downloadStore.download { percent ->
                    runOnUiThread {
                        downloadPercent = percent
                        refreshModel()
                    }
                }
                runOnUiThread {
                    downloadingVariant = null
                    setModeControlsEnabled(true)
                    refresh()
                    toast(getString(R.string.model_ready))
                }
            } catch (error: Exception) {
                runOnUiThread {
                    downloadingVariant = null
                    failedVariant = variant
                    setModeControlsEnabled(true)
                    refreshModel()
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

    private fun optionLabel(title: String, summary: String): CharSequence {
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

    /** Applies the saved style and colours to the miniature keyboard above this section. */
    private fun refreshVisualizer() {
        val style = VisualizerPrefs.style(this)
        val checked = when (style) {
            VisualizerStyle.WAVE -> R.id.visualizer_wave
            VisualizerStyle.GLOW -> R.id.visualizer_glow
            VisualizerStyle.DOT_MATRIX -> R.id.visualizer_dot_matrix
        }
        if (visualizerGroup.checkedRadioButtonId != checked) visualizerGroup.check(checked)
        keyboardPreview.visualizerStyle = style
        keyboardPreview.visualizerColor = VisualizerPrefs.color(this, style)
        keyboardPreview.visualizerBackground = VisualizerPrefs.background(this, style)
        updateSwatch(
            visualizerDotColorSwatch,
            VisualizerPrefs.color(this, VisualizerStyle.DOT_MATRIX),
        )
        updateSwatch(
            visualizerDotBackgroundSwatch,
            VisualizerPrefs.background(this, VisualizerStyle.DOT_MATRIX),
        )
        updateSwatch(
            visualizerWaveColorSwatch,
            VisualizerPrefs.color(this, VisualizerStyle.WAVE),
        )
        updateSwatch(
            visualizerWaveBackgroundSwatch,
            VisualizerPrefs.background(this, VisualizerStyle.WAVE),
        )
        updateSwatch(
            visualizerGlowBackgroundSwatch,
            VisualizerPrefs.background(this, VisualizerStyle.GLOW),
        )
        val glowColours = VisualizerPrefs.glowColours(this)
        for (index in visualizerGlowColorSwatches.indices) {
            updateSwatch(visualizerGlowColorSwatches[index], glowColours[index])
        }
        keyboardPreview.visualizerPalette =
            if (style == VisualizerStyle.GLOW) glowColours else IntArray(0)
        showColorsFor(style)
    }

    /**
     * The colour rows follow the selected animation, so the section never lists
     * options the preview is not using. A new group fades in so the change is
     * noticeable without the list jumping.
     */
    private fun showColorsFor(style: VisualizerStyle) {
        val groups = arrayOf(
            VisualizerStyle.DOT_MATRIX to visualizerDotColors,
            VisualizerStyle.WAVE to visualizerWaveColors,
            VisualizerStyle.GLOW to visualizerGlowColors,
        )
        for ((groupStyle, group) in groups) {
            val show = groupStyle == style
            val wasShown = group.visibility == View.VISIBLE
            group.visibility = if (show) View.VISIBLE else View.GONE
            if (show && !wasShown) {
                group.animate().cancel()
                group.alpha = 0f
                group.animate().alpha(1f).setDuration(140L).start()
            } else {
                group.animate().cancel()
                group.alpha = 1f
            }
        }
        val label = getString(
            when (style) {
                VisualizerStyle.DOT_MATRIX -> R.string.visualizer_dot_matrix
                VisualizerStyle.WAVE -> R.string.visualizer_wave
                VisualizerStyle.GLOW -> R.string.visualizer_glow
            },
        )
        visualizerColorsHelp.text = if (style == VisualizerStyle.GLOW) {
            getString(R.string.visualizer_colors_help_glow)
        } else {
            getString(R.string.visualizer_colors_help, label)
        }
    }

    private fun bindColorRow(
        row: View,
        titleRes: Int,
        style: VisualizerStyle,
        background: Boolean,
    ) {
        row.setOnClickListener {
            val current = if (background) {
                VisualizerPrefs.background(this, style)
            } else {
                VisualizerPrefs.color(this, style)
            }
            showColorPicker(getString(titleRes), current) { picked ->
                if (background) {
                    VisualizerPrefs.setBackground(this, style, picked)
                } else {
                    VisualizerPrefs.setColor(this, style, picked)
                }
                refreshVisualizer()
            }
        }
    }

    /** One of the glow's four blend colours; the sweep runs through them in order. */
    private fun bindGlowColorRow(row: View, index: Int) {
        row.setOnClickListener {
            val colours = VisualizerPrefs.glowColours(this)
            showColorPicker(getString(R.string.visualizer_color_number, index + 1), colours[index]) {
                VisualizerPrefs.setGlowColour(this, index, it)
                refreshVisualizer()
            }
        }
    }

    private fun updateSwatch(view: View, color: Int) {
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(1), getColor(R.color.control_outline))
        }
    }

    /**
     * A compact palette plus a hex field. Framework-only, so there is no
     * third-party colour picker and the dialog matches the rest of Settings.
     */
    private fun showColorPicker(title: String, current: Int, onPicked: (Int) -> Unit) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(4))
        }
        val grid = GridLayout(this).apply {
            columnCount = COLOR_COLUMNS
            useDefaultMargins = false
        }
        val hexField = EditText(this).apply {
            setText(hexColor(current))
            hint = getString(R.string.visualizer_color_hex)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setSingleLine()
        }
        val swatches = mutableListOf<View>()
        var selected = current

        fun paintSelection() {
            for (swatch in swatches) {
                val color = swatch.tag as Int
                val drawable = swatch.background as? GradientDrawable ?: continue
                val chosen = color == selected
                drawable.setStroke(
                    dp(if (chosen) 3 else 1),
                    getColor(if (chosen) R.color.brand else R.color.control_outline),
                )
            }
        }

        for (color in COLOR_PALETTE) {
            val swatch = View(this).apply {
                tag = color
                contentDescription = hexColor(color)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selected = color
                    hexField.setText(hexColor(color))
                    paintSelection()
                }
            }
            grid.addView(
                swatch,
                GridLayout.LayoutParams().apply {
                    width = dp(40)
                    height = dp(40)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                },
            )
            swatches += swatch
        }
        paintSelection()

        content.addView(grid)
        content.addView(
            hexField,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) },
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed = parseHexColor(hexField.text.toString())
                if (parsed == null) {
                    toast(getString(R.string.visualizer_color_invalid))
                } else {
                    onPicked(parsed)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }

    private fun parseHexColor(value: String): Int? {
        val raw = value.trim().removePrefix("#")
        if (raw.length != 6 && raw.length != 8) return null
        return runCatching { Color.parseColor("#$raw") }.getOrNull()
    }

    private fun hexColor(color: Int): String =
        String.format(Locale.US, "#%06X", color and 0xFFFFFF)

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

    /** Keeps the AI rows in step with the saved key, style and switch. */
    private fun refreshAi() {
        aiAutoPolish.setOnCheckedChangeListener(null)
        aiAutoPolish.isChecked = AiPrefs.autoPolish(this)
        aiAutoPolish.setOnCheckedChangeListener { _, checked ->
            AiPrefs.setAutoPolish(this, checked)
            if (checked && !AiPrefs.hasKey(this)) showApiKeyDialog()
        }
        val key = AiPrefs.apiKey(this)
        aiApiKeySummary.text = if (key.isEmpty()) {
            getString(R.string.ai_api_key_summary_missing)
        } else {
            getString(R.string.ai_api_key_summary_saved, AiPrefs.mask(key))
        }
        val style = AiPrefs.style(this)
        aiWritingStyleSummary.text = getString(
            R.string.ai_writing_style_summary,
            getString(style.labelRes),
            styleSummary(style),
        )
    }

    private fun styleSummary(style: WritingStyle): String = getString(
        when (style) {
            WritingStyle.NATURAL -> R.string.ai_style_natural_summary
            WritingStyle.FORMAL -> R.string.ai_style_formal_summary
            WritingStyle.CASUAL -> R.string.ai_style_casual_summary
        },
    )

    private fun showHfTokenDialog() {
        showSecretDialog(
            titleRes = R.string.hf_token_dialog_title,
            existing = HuggingFacePrefs.token(this),
            hintRes = R.string.hf_token_hint,
            helpRes = R.string.hf_token_help,
            noteRes = R.string.hf_token_note,
            invalidRes = R.string.hf_token_invalid,
            onSave = { HuggingFacePrefs.setToken(this, it) },
            onRemove = { HuggingFacePrefs.setToken(this, "") },
            onDismiss = { refreshModel() },
        )
    }

    /** The key dialog from the design: stored on device, never shown in full. */
    private fun showApiKeyDialog() {
        showSecretDialog(
            titleRes = R.string.ai_api_key_dialog_title,
            existing = AiPrefs.apiKey(this),
            hintRes = R.string.ai_api_key_hint,
            helpRes = R.string.ai_api_key_help,
            noteRes = R.string.ai_api_key_note,
            invalidRes = R.string.ai_api_key_invalid,
            onSave = { AiPrefs.setApiKey(this, it) },
            onRemove = {
                AiPrefs.setApiKey(this, "")
                // Auto-polish has nothing to run on without a key.
                AiPrefs.setAutoPolish(this, false)
            },
            onDismiss = {
                // Turning the switch on without saving a key leaves it off.
                if (!AiPrefs.hasKey(this) && aiAutoPolish.isChecked) {
                    aiAutoPolish.setOnCheckedChangeListener(null)
                    aiAutoPolish.isChecked = false
                    AiPrefs.setAutoPolish(this, false)
                }
                refreshAi()
            },
        )
    }

    private fun showSecretDialog(
        titleRes: Int,
        existing: String,
        hintRes: Int,
        helpRes: Int,
        noteRes: Int,
        invalidRes: Int,
        onSave: (String) -> Unit,
        onRemove: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        val field = EditText(this).apply {
            setText(existing)
            hint = getString(hintRes)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val help = TextView(this).apply {
            text = getString(helpRes)
            setTextColor(getColor(R.color.text_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        val note = TextView(this).apply {
            text = getString(noteRes)
            setTextColor(getColor(R.color.text_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(8), 0, 0)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(help)
            addView(
                field,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) },
            )
            addView(note)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setView(content)
            .setPositiveButton(R.string.ai_api_key_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.ai_api_key_remove, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = field.text.toString().trim()
                if (value.isEmpty()) {
                    toast(getString(invalidRes))
                } else {
                    onSave(value)
                    dialog.dismiss()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).apply {
                isEnabled = existing.isNotEmpty()
                setOnClickListener {
                    onRemove()
                    dialog.dismiss()
                }
            }
        }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
    }

    private fun showWritingStyleDialog() {
        val styles = WritingStyle.entries
        val labels = styles.map { style ->
            optionLabel(getString(style.labelRes), styleSummary(style))
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_style_dialog_title)
            .setSingleChoiceItems(labels, styles.indexOf(AiPrefs.style(this))) { dialog, which ->
                AiPrefs.setStyle(this, styles[which])
                dialog.dismiss()
                refreshAi()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_MIC = 1001
        private const val COLOR_COLUMNS = 5
        private val COLOR_PALETTE = intArrayOf(
            0xFF202124.toInt(), 0xFF5F6368.toInt(), 0xFFBDC1C6.toInt(), 0xFFF1F3F4.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFD93025.toInt(), 0xFFEA4335.toInt(), 0xFFFF6D5B.toInt(), 0xFFE8710A.toInt(),
            0xFFFBBC04.toInt(),
            0xFF188038.toInt(), 0xFF34A853.toInt(), 0xFF7CB342.toInt(), 0xFF12B5CB.toInt(),
            0xFF24C1E0.toInt(),
            0xFF0B57D0.toInt(), 0xFF1A73E8.toInt(), 0xFF34B7F1.toInt(), 0xFF8AB4F8.toInt(),
            0xFFA142F4.toInt(),
            0xFF9334E6.toInt(), 0xFFF538A0.toInt(), 0xFFFF6D9C.toInt(), 0xFF00BFA5.toInt(),
            0xFF000000.toInt(),
        )
    }
}
