package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.diagnostics.EventLog
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActionHistoryViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_event_log", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `history reads actions and clears them`() {
        EventLog.addAction(context, "set_timer", true, "Timer set for 5 minutes")
        val viewModel = ActionHistoryViewModel(ActionHistoryData(context))

        assertTrue(viewModel.state.value.entries.any { it.label == "Timer" })

        viewModel.clear()

        assertTrue(viewModel.state.value.entries.isEmpty())
        assertTrue(EventLog.actionHistory(context).isEmpty())
    }
}
