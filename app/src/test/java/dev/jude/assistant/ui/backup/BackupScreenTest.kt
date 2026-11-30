package dev.jude.assistant.ui.backup

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class BackupScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `loading state shows the loading label`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackupScreen(state = BackupUiState.Loading, onBack = {}, actions = BackupActions())
            }
        }
        compose.onNodeWithText("Loading the backup settings.", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `ready state renders the backup and schedule rows`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackupScreen(
                    state = BackupUiState.Ready(
                        paired = true,
                        schedule = BackupSchedule(
                            enabled = true,
                            folderLabel = "Backups",
                            lastRunAt = 0L,
                            lastResult = null,
                        ),
                    ),
                    onBack = {},
                    actions = BackupActions(),
                )
            }
        }
        compose.onNodeWithText("Back up now").assertExists()
        compose.onNodeWithText("Weekly backup").assertExists()
        compose.onNodeWithText("Backups").assertExists()
        compose.onNodeWithText("Not run yet").assertExists()
    }

    @Test
    fun `failed state shows its message and retries`() {
        var retries = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BackupScreen(
                    state = BackupUiState.Failed("no preferences"),
                    onBack = {},
                    actions = BackupActions(retry = { retries++ }),
                )
            }
        }
        compose.onNodeWithText("no preferences").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }
}
