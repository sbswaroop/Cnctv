package app.cnctv.ui.dialog

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.cnctv.R
import app.cnctv.data.prefs.SettingsStore
import app.cnctv.ui.AccentStyler
import app.cnctv.ui.adapter.SimplePillAdapter
import app.cnctv.ui.adapter.SimplePillItem

class SetupOverlay(
    private val context: Context,
    private val rootView: View,
    private val settings: SettingsStore,
    private val onAccentPreview: (Int) -> Unit,
    private val onToast: (String) -> Unit,
    private val onOpenQrSetup: () -> Unit = {},
    private val onComplete: () -> Unit
) {

    private enum class Step {
        MANIFEST,
        LANGUAGES,
        SKIP_LANGUAGE,
        ACCENT
    }

    private val stepLabel: TextView = rootView.findViewById(R.id.setupStepLabel)
    private val titleView: TextView = rootView.findViewById(R.id.setupTitle)
    private val subtitleView: TextView = rootView.findViewById(R.id.setupSubtitle)
    private val manifestInput: EditText = rootView.findViewById(R.id.setupManifestInput)
    private val recycler: RecyclerView = rootView.findViewById(R.id.setupRecyclerView)
    private val btnBack: TextView = rootView.findViewById(R.id.btnSetupBack)
    private val btnNext: TextView = rootView.findViewById(R.id.btnSetupNext)

    private var currentStep = Step.MANIFEST
    private val selectedLanguages = linkedSetOf("Hindi", "English")
    private var selectedAccentHex = settings.accentColorHex
    private var accentColor = AccentStyler.parseColor(selectedAccentHex)

    private val adapter = SimplePillAdapter(
        onItemClick = { item -> handleItemClick(item) },
        onItemFocused = { item ->
            if (currentStep == Step.ACCENT && item.id.startsWith("accent:")) {
                val hex = item.id.removePrefix("accent:")
                selectedAccentHex = hex
                val color = AccentStyler.parseColor(hex)
                recycler.post {
                    if (!isVisible() || currentStep != Step.ACCENT) return@post
                    applyAccent(color)
                    onAccentPreview(color)
                }
            }
        }
    )

    init {
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.itemAnimator = null
        recycler.adapter = adapter
        btnBack.setOnClickListener { handleBack() }
        btnNext.setOnClickListener { advanceFromStep() }
        applyAccent(accentColor)
    }

    fun applyAccent(color: Int) {
        accentColor = color
        adapter.setAccentColor(color)
        val d = context.resources.displayMetrics.density
        val r = 10f * d
        val normalBg = Color.parseColor("#24FFFFFF")
        listOf(btnBack, btnNext).forEach { btn ->
            btn.background = AccentStyler.squareButtonBackground(color, r, (1f * d).toInt(), normalBg)
            btn.setTextColor(AccentStyler.pillTextColor(color))
        }
    }

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun show() {
        rootView.visibility = View.VISIBLE
        manifestInput.setText(settings.manifestUrls.joinToString("\n"))
        if (settings.excludedLanguages.isNotEmpty()) {
            selectedLanguages.clear()
            selectedLanguages.addAll(ALL_LANGUAGES.filter { it !in settings.excludedLanguages })
        }
        renderStep(Step.MANIFEST, resetFocus = true)
    }

    fun hide() {
        hideKeyboard()
        rootView.visibility = View.GONE
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(manifestInput.windowToken, 0)
    }

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        when (currentStep) {
            Step.MANIFEST -> return true
            Step.LANGUAGES -> renderStep(Step.MANIFEST, resetFocus = true)
            Step.SKIP_LANGUAGE -> renderStep(Step.LANGUAGES, resetFocus = true)
            Step.ACCENT -> renderStep(Step.SKIP_LANGUAGE, resetFocus = true)
        }
        return true
    }

    private fun renderStep(step: Step, resetFocus: Boolean) {
        currentStep = step
        when (step) {
            Step.MANIFEST -> {
                stepLabel.text = "STEP 1 OF 4"
                titleView.text = "Addon Manifest URL"
                subtitleView.text = "Paste your addon manifest.json URL to load channels. You can change this anytime in Settings."
                manifestInput.visibility = View.VISIBLE
                recycler.visibility = View.VISIBLE
                adapter.submitList(listOf(SimplePillItem("open_qr_setup", "Scan QR Code from Phone (Same Wi-Fi)", "Quick Setup")))
                btnBack.visibility = View.GONE
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Continue"
                if (resetFocus) {
                    manifestInput.post { manifestInput.requestFocus() }
                }
                return
            }
            Step.LANGUAGES -> {
                hideKeyboard()
                manifestInput.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = "STEP 2 OF 4"
                titleView.text = "Select Your Languages"
                subtitleView.text = "Only channels in your selected languages will be enabled. You can change this anytime in Settings."
                btnBack.visibility = View.VISIBLE
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Continue"

                val items = buildList {
                    add(SimplePillItem("select_all", "Enable All Languages", ""))
                    add(SimplePillItem("clear_all", "Clear Selection", ""))
                    for (lang in ALL_LANGUAGES) {
                        val enabled = lang in selectedLanguages
                        add(SimplePillItem("lang:$lang", lang, "", checked = enabled))
                    }
                }
                adapter.submitList(items)
            }
            Step.SKIP_LANGUAGE -> {
                manifestInput.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = "STEP 3 OF 4"
                titleView.text = "Skip Language Selection?"
                subtitleView.text = "When enabled, selecting a category in TV Guide opens all your enabled channels directly without asking for a language first."
                btnBack.visibility = View.VISIBLE
                btnNext.visibility = View.GONE

                adapter.submitList(
                    listOf(
                        SimplePillItem("skip:true", "Yes, Enable (Recommended)", if (settings.noLanguageFilterMode) "Selected" else ""),
                        SimplePillItem("skip:false", "No, Ask Every Time", if (!settings.noLanguageFilterMode) "Selected" else "")
                    )
                )
            }
            Step.ACCENT -> {
                manifestInput.visibility = View.GONE
                recycler.visibility = View.VISIBLE
                stepLabel.text = "STEP 4 OF 4"
                titleView.text = "Choose Accent Color"
                subtitleView.text = "Pick your highlight color for menus and buttons. You can change this anytime in Settings."
                btnBack.visibility = View.VISIBLE
                btnNext.visibility = View.VISIBLE
                btnNext.text = "Finish"

                val items = AccentStyler.PRESETS.map { preset ->
                    val selected = settings.accentColorHex.equals(preset.hex, ignoreCase = true)
                    SimplePillItem("accent:${preset.hex}", preset.name, if (selected) "Selected" else "")
                }
                adapter.submitList(items)
            }
        }

        if (resetFocus) {
            recycler.scrollToPosition(0)
            recycler.post {
                val startIdx = if (step == Step.LANGUAGES) 2 else 0
                recycler.findViewHolderForAdapterPosition(startIdx)?.itemView?.requestFocus()
            }
        }
    }

    private fun handleItemClick(item: SimplePillItem) {
        when {
            item.id == "open_qr_setup" -> onOpenQrSetup()
            item.id == "select_all" -> {
                selectedLanguages.clear()
                selectedLanguages.addAll(ALL_LANGUAGES)
                renderStep(Step.LANGUAGES, resetFocus = false)
            }
            item.id == "clear_all" -> {
                selectedLanguages.clear()
                renderStep(Step.LANGUAGES, resetFocus = false)
            }
            item.id.startsWith("lang:") -> {
                val lang = item.id.removePrefix("lang:")
                if (lang in selectedLanguages) selectedLanguages.remove(lang) else selectedLanguages.add(lang)
                renderStep(Step.LANGUAGES, resetFocus = false)
            }
            item.id.startsWith("skip:") -> {
                settings.noLanguageFilterMode = item.id.removePrefix("skip:") == "true"
                renderStep(Step.ACCENT, resetFocus = true)
            }
            item.id.startsWith("accent:") -> {
                val hex = item.id.removePrefix("accent:")
                selectedAccentHex = hex
                settings.accentColorHex = hex
                val color = AccentStyler.parseColor(hex)
                applyAccent(color)
                onAccentPreview(color)
                finishSetup()
            }
        }
    }

    private fun advanceFromStep() {
        when (currentStep) {
            Step.MANIFEST -> {
                val urls = manifestInput.text.toString().lines()
                    .map { SettingsStore.resolveManifestInput(it) }
                    .filter { it.isNotEmpty() }
                if (urls.isEmpty()) {
                    onToast("Please enter a manifest URL")
                    return
                }
                settings.manifestUrls = urls
                renderStep(Step.LANGUAGES, resetFocus = true)
            }
            Step.LANGUAGES -> {
                if (selectedLanguages.isEmpty()) {
                    onToast("Select at least one language")
                    return
                }
                settings.excludedLanguages = (ALL_LANGUAGES.toSet() - selectedLanguages)
                renderStep(Step.SKIP_LANGUAGE, resetFocus = true)
            }
            Step.SKIP_LANGUAGE -> renderStep(Step.ACCENT, resetFocus = true)
            Step.ACCENT -> finishSetup()
        }
    }

    private fun finishSetup() {
        settings.accentColorHex = selectedAccentHex
        if (selectedLanguages.isNotEmpty()) {
            settings.excludedLanguages = (ALL_LANGUAGES.toSet() - selectedLanguages)
        }
        settings.hasCompletedSetup = true
        hide()
        onComplete()
    }

    companion object {
        private val ALL_LANGUAGES = listOf(
            "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Kannada",
            "Bengali", "Marathi", "Gujarati", "Punjabi", "Odia",
            "Bhojpuri", "Assamese", "Urdu", "Others"
        )
    }
}
