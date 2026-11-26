package dev.jude.assistant

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import dev.jude.assistant.databinding.ActivityVoiceSettingsBinding
import kotlin.math.roundToInt

/** Voice and input options: capture behavior, reply readback, and the Soniox voice profile. */
class VoiceSettingsActivity : JudeActivity() {

    private lateinit var binding: ActivityVoiceSettingsBinding
    private lateinit var views: SettingsViews
    private val palette by lazy { JudePalette(this) }
    private val previewTokens by lazy {
        TokenProvider(BackendConfig(this).connection)
    }
    private var previewEngine: SonioxTtsEngine? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityVoiceSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
        buildContent()
    }

    override fun onDestroy() {
        previewEngine?.stop()
        super.onDestroy()
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section(getString(R.string.section_input))
        views.switchRow(
            getString(R.string.settings_voice_auto_send_title),
            getString(R.string.settings_voice_auto_send_subtitle),
            VoiceSettings.autoSend(this),
        ) { enabled -> VoiceSettings.setAutoSend(this, enabled) }

        views.switchRow(
            getString(R.string.settings_voice_wait_title),
            getString(R.string.settings_voice_wait_subtitle),
            VoiceSettings.vadGate(this),
        ) { enabled -> VoiceSettings.setVadGate(this, enabled) }

        views.section(getString(R.string.section_replies))
        views.switchRow(
            getString(R.string.settings_voice_speak_replies_title),
            getString(R.string.settings_voice_speak_replies_subtitle),
            VoiceSettings.spokenReplies(this),
        ) { enabled -> VoiceSettings.setSpokenReplies(this, enabled) }

        views.section("VOICE")
        val defaultVoice = VoiceSettings.defaultVoice(this)
        views.buttonRow(
            "Voice",
            "$defaultVoice · ${VoiceProfile.character(defaultVoice)}",
        ) { pickVoice(null) }

        voiceOverrideRow("en", "English voice")
        voiceOverrideRow("hu", "Hungarian voice")

        views.buttonRow(
            "Speaking rate",
            "${VoiceProfile.speedLabel(VoiceSettings.speed(this))} · between 0.70× and 1.30×",
        ) { pickSpeed() }
    }

    private fun voiceOverrideRow(language: String, title: String) {
        val override = VoiceSettings.languageVoice(this, language)
        val subtitle = if (override == null) {
            "Same as default"
        } else {
            "$override · ${VoiceProfile.character(override)}"
        }
        views.buttonRow(title, subtitle) { pickVoice(language) }
    }

    /**
     * [language] null picks the default voice for every language; otherwise the row sets an
     * override, with "Same as default" as the first entry.
     */
    private fun pickVoice(language: String?) {
        val voices = VoiceProfile.VOICES
        val current = if (language == null) {
            VoiceSettings.defaultVoice(this)
        } else {
            VoiceSettings.languageVoice(this, language)
        }

        val labels = buildList {
            if (language != null) add("Same as default")
            voices.forEach { add("${it.id} — ${it.character}") }
        }
        val checked = when {
            language != null && current == null -> 0
            language != null -> voices.indexOfFirst { it.id == current } + 1
            else -> voices.indexOfFirst { it.id == current }.coerceAtLeast(0)
        }

        AlertDialog.Builder(this)
            .setTitle(if (language == null) "Voice" else "${languageName(language)} voice")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                if (language == null) {
                    VoiceSettings.setDefaultVoice(this, voices[which].id)
                } else if (which == 0) {
                    VoiceSettings.setLanguageVoice(this, language, null)
                } else {
                    VoiceSettings.setLanguageVoice(this, language, voices[which - 1].id)
                }
                dialog.dismiss()
                buildContent()
                previewVoice(if (language == null) "en" else language)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickSpeed() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(views.dp(24), views.dp(8), views.dp(24), 0)
        }
        val speedLabel = TextView(this).apply {
            setTextColor(palette.textPrimary)
            textSize = 16f
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val hint = TextView(this).apply {
            setTextColor(palette.textSecondary)
            textSize = 12f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, views.dp(4), 0, 0)
        }
        val seek = SeekBar(this).apply {
            max = 12
            progress = ((VoiceProfile.clampSpeed(VoiceSettings.speed(this@VoiceSettingsActivity)) -
                VoiceProfile.MIN_SPEED) / SPEED_STEP).roundToInt().coerceIn(0, 12)
        }
        container.addView(speedLabel)
        container.addView(seek)
        container.addView(hint)

        fun render(progress: Int) {
            val speed = speedAt(progress)
            speedLabel.text = VoiceProfile.speedLabel(speed)
            hint.text = when {
                speed < 1f -> "Slower than normal"
                speed > 1f -> "Faster than normal"
                else -> "Normal"
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) =
                render(progress)

            override fun onStartTrackingTouch(bar: SeekBar?) = Unit

            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })
        render(seek.progress)

        AlertDialog.Builder(this)
            .setTitle("Speaking rate")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                VoiceSettings.setSpeed(this, speedAt(seek.progress))
                buildContent()
            }
            .setNeutralButton("Preview") { _, _ ->
                VoiceSettings.setSpeed(this, speedAt(seek.progress))
                buildContent()
                previewVoice("en")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun previewVoice(language: String) {
        val engine = previewEngine ?: SonioxTtsEngine().also { previewEngine = it }
        engine.stop()
        val text = if (language == "hu") {
            "Szia, Jude vagyok. Így fogok beszélni."
        } else {
            "Hi, I'm Jude. This is how I sound."
        }
        previewTokens.fetch("tts") { result ->
            runOnUiThread {
                result.onSuccess { key ->
                    engine.speak(
                        text,
                        language,
                        VoiceSettings.voiceFor(this, language),
                        VoiceSettings.speed(this),
                        key,
                        object : SonioxTtsEngine.Listener {
                            override fun onSpeakingStarted() = Unit
                            override fun onFinished() = Unit
                            override fun onError(message: String) {
                                Toast.makeText(
                                    this@VoiceSettingsActivity,
                                    "Could not play the preview: $message",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        },
                    )
                }.onFailure { error ->
                    Toast.makeText(
                        this@VoiceSettingsActivity,
                        "Could not play the preview: ${error.message}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun speedAt(progress: Int): Float =
        VoiceProfile.MIN_SPEED + progress * SPEED_STEP

    private fun languageName(language: String): String = when (language) {
        "en" -> "English"
        "hu" -> "Hungarian"
        else -> language.uppercase()
    }

    companion object {
        private const val SPEED_STEP = 0.05f
    }
}
