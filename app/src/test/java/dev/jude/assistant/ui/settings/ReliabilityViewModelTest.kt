package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReliabilityViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        for (name in listOf("jude_self_test", "jude_reminders", "jude_event_log")) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun `self-test schedules a reminder and moves to waiting`() {
        val viewModel = ReliabilityViewModel(ReliabilityData(context))
        assertEquals(ReliabilitySelfTest.NONE, viewModel.state.value.snapshot.selfTest.status)

        viewModel.startSelfTest()

        assertTrue(viewModel.state.value.selfTestScheduled)
        assertEquals(ReliabilitySelfTest.WAITING, viewModel.state.value.snapshot.selfTest.status)
    }
}
