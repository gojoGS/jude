package dev.jude.assistant

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.databinding.ActivityVoiceSettingsBinding

/** Voice and input options. Controls arrive in follow-up work; this screen is the landing place. */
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
        views.paragraph("Spoken replies are on. Voice and text input controls will appear here.")
    }
}
