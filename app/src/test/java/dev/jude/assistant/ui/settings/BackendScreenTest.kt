package dev.jude.assistant.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.backend.BackendUrlProblem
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
class BackendScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(notice: BackendNotice? = null) = BackendUiState(
        url = "https://laptop:8443",
        token = "secret-token",
        source = BackendSource.SAVED,
        configured = true,
        notice = notice,
    )

    @Test
    fun `loaded values and source are shown`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackendScreen(
                    state = state(),
                    onBack = {},
                    onUrlChange = {},
                    onTokenChange = {},
                    onSave = {},
                    onTest = {},
                    onConsumeNotice = {},
                )
            }
        }
        compose.onNodeWithText("Saved on this phone").assertExists()
        compose.onNodeWithText("https://laptop:8443").assertExists()
        compose.onNodeWithText("secret-token").assertExists()
        compose.onNodeWithText("Save").assertExists()
    }

    @Test
    fun `save and test actions are wired`() {
        var saves = 0
        var tests = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackendScreen(
                    state = state(),
                    onBack = {},
                    onUrlChange = {},
                    onTokenChange = {},
                    onSave = { saves++ },
                    onTest = { tests++ },
                    onConsumeNotice = {},
                )
            }
        }
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.onNodeWithText("Test connection").performScrollTo().performClick()
        assertEquals(1, saves)
        assertEquals(1, tests)
    }

    @Test
    fun `invalid url is reported`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackendScreen(
                    state = state(notice = BackendNotice.InvalidUrl(BackendUrlProblem.BLANK)),
                    onBack = {},
                    onUrlChange = {},
                    onTokenChange = {},
                    onSave = {},
                    onTest = {},
                    onConsumeNotice = {},
                )
            }
        }
        compose.onNodeWithText("Enter the backend URL.").assertExists()
    }

    @Test
    fun `incomplete saved values are called out`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackendScreen(
                    state = BackendUiState(
                        url = "",
                        token = "",
                        source = BackendSource.SAVED,
                        configured = false,
                        notice = null,
                    ),
                    onBack = {},
                    onUrlChange = {},
                    onTokenChange = {},
                    onSave = {},
                    onTest = {},
                    onConsumeNotice = {},
                )
            }
        }
        compose.onNodeWithText("Saved on this phone, but incomplete").assertExists()
    }
}
