package dev.jude.assistant.ui.settings

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenAwarenessScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(
        enabled: Boolean = true,
        askEveryTime: Boolean = true,
        access: ScreenAwarenessAccess = ScreenAwarenessAccess.GRANTED,
        blockedCount: Int = 2,
    ) = ScreenAwarenessUiState(
        enabled = enabled,
        askEveryTime = askEveryTime,
        access = access,
        blockedCount = blockedCount,
    )

    @Test
    fun `loaded screen awareness shows its sections and summaries`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ScreenAwarenessScreen(
                    state = state(),
                    onBack = {},
                    onOpenAccessSettings = {},
                    onToggleEnabled = {},
                    onToggleAsk = {},
                    onBlockedApps = {},
                    onDismissPermissionPrompt = {},
                )
            }
        }
        compose.onNodeWithText("TEXT ONLY, ON DEMAND").assertExists()
        compose.onNodeWithText("ACCESS").assertExists()
        compose.onNodeWithText("OPT-IN").assertExists()
        compose.onNodeWithText("APPS").assertExists()
        compose.onNodeWithText("HOW IT WORKS").assertExists()
        compose.onNodeWithText("GRANTED", substring = true).assertExists()
        compose.onNodeWithText("2 apps opted out").assertExists()
        compose.onNodeWithText("Allow Read screen").assertExists()
        compose.onNodeWithText("Ask every time").assertExists()
    }

    @Test
    fun `allow switch reports its new value`() {
        var enabled: Boolean? = null
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ScreenAwarenessScreen(
                    state = state(enabled = false),
                    onBack = {},
                    onOpenAccessSettings = {},
                    onToggleEnabled = {
                        enabled = it
                    },
                    onToggleAsk = {},
                    onBlockedApps = {},
                    onDismissPermissionPrompt = {},
                )
            }
        }
        compose.onAllNodes(isToggleable())[0].performScrollTo().performClick()
        assertEquals(true, enabled)
    }
}
