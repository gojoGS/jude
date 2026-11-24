package dev.jude.assistant

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.databinding.ActivityVoiceSettingsBinding

/** Voice and input options. Input settings arrive in follow-up work. */
class VoiceSettingsActivity : JudeActivity() {

    private lateinit var binding: ActivityVoiceSettingsBinding
    private lateinit var views: SettingsViews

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
    }
}

