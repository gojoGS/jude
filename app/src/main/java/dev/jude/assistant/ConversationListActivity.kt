package dev.jude.assistant

import android.os.Bundle
import android.view.WindowInsets
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updatePadding
import dev.jude.assistant.databinding.ActivityConversationListBinding

/**
 * Placeholder conversation list. A follow-up task adds real history rows; for now it only proves
 * the header and navigation wiring.
 */
class ConversationListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConversationListBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityConversationListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            binding.header.updatePadding(top = bars.top + dp(10))
            insets
        }
        binding.root.requestApplyInsets()

        binding.title.typeface = resources.getFont(R.font.poppins_bold)
        binding.back.setOnClickListener { finish() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
