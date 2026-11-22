package dev.jude.assistant

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.databinding.ActivityVoiceSettingsBinding

/** Voice and input options. Input settings arrive in follow-up work. */
class VoiceSettingsActivity : AppCompatActivity() {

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

        views.section("INPUT")
        views.switchRow(
            "Send after a pause",
            "Send the message when you stop speaking. Off: tap the orb to send.",
            VoiceSettings.autoSend(this),
        ) { enabled -> VoiceSettings.setAutoSend(this, enabled) }

        views.switchRow(
            "Wait for speech",
            "Do not connect or send until you start talking. Off starts the Soniox session immediately.",
            VoiceSettings.vadGate(this),
        ) { enabled -> VoiceSettings.setVadGate(this, enabled) }

        views.section("REPLIES")
        views.switchRow(
            "Speak replies",
            "Read answers aloud with Soniox. Turn off for text-only answers.",
            VoiceSettings.spokenReplies(this),
        ) { enabled -> VoiceSettings.setSpokenReplies(this, enabled) }
    }
}
