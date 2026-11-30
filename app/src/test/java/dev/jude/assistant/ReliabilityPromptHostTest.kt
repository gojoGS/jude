package dev.jude.assistant

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.diagnostics.ReliabilityWatchStore
import dev.jude.assistant.diagnostics.currentReliabilityGrants
import dev.jude.assistant.diagnostics.reliabilityPrompt
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.settings.ReliabilityAttentionHost
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The first-run prompt is a dismissible window over the app, and acknowledging it sticks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReliabilityPromptHostTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_reliability_watch", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `first run shows the checklist and dismissing acknowledges it`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ReliabilityAttentionHost()
            }
        }

        compose.onNodeWithText("Keep Jude running in the background").assertExists()
        compose.onNodeWithText("Battery optimization").assertExists()

        compose.onNodeWithText("Got it").performSemanticsAction(SemanticsActions.OnClick)

        // The stored watch is the acknowledgment: the first run is not offered again.
        val watch = ReliabilityWatchStore(context).load()
        assertNull(reliabilityPrompt(watch, currentReliabilityGrants(context)))
    }
}
