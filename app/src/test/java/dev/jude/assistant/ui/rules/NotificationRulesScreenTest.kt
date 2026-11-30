package dev.jude.assistant.ui.rules

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.R
import dev.jude.assistant.automation.NotificationRuleMode
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationRulesScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val row = NotificationRuleRow(
        index = 0,
        label = "Alpha",
        packageName = "com.a",
        mode = NotificationRuleMode.MUTE,
        senderFilter = "Ana",
        note = "why",
    )

    @Test
    fun `loaded rules show the app, mode, sender, and note`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                NotificationRulesScreen(
                    state = NotificationRulesUiState(rules = listOf(row)),
                    onBack = {},
                    callbacks = object : NotificationRulesCallbacks {},
                )
            }
        }
        compose.onNodeWithText("NOTIFICATIONS").assertExists()
        compose.onNodeWithText("Alpha").assertExists()
        compose.onNodeWithText(
            "Mute · Sender contains \"Ana\" · why",
            substring = true,
        ).assertExists()
        compose.onNodeWithText("Add rule").assertExists()
    }

    @Test
    fun `an empty list shows the empty state`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                NotificationRulesScreen(
                    state = NotificationRulesUiState(),
                    onBack = {},
                    callbacks = object : NotificationRulesCallbacks {},
                )
            }
        }
        val empty = ApplicationProvider.getApplicationContext<Context>().getString(R.string.notif_rules_empty)
        compose.onNodeWithText(empty).assertExists()
    }

    @Test
    fun `the editor shows its validation message`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                NotificationRulesScreen(
                    state = NotificationRulesUiState(
                        editor = RuleEditor(
                            packageName = "com.a",
                            label = "Alpha",
                            error = RuleEditorError.SENDER_TOO_LONG,
                        ),
                    ),
                    onBack = {},
                    callbacks = object : NotificationRulesCallbacks {},
                )
            }
        }
        compose.onNodeWithText("The sender filter can be at most 80 characters.").assertExists()
        compose.onNodeWithText("com.a", substring = true).assertExists()
    }

    @Test
    fun `the app picker lists loaded choices and the package path`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                NotificationRulesScreen(
                    state = NotificationRulesUiState(
                        picker = RuleAppPicker(
                            choices = listOf(
                                RuleAppChoice(label = "Alpha", packageName = "com.a"),
                                RuleAppChoice(label = "Beta", packageName = "com.b"),
                            ),
                        ),
                    ),
                    onBack = {},
                    callbacks = object : NotificationRulesCallbacks {},
                )
            }
        }
        compose.onNodeWithText("Alpha · com.a").assertExists()
        compose.onNodeWithText("Beta · com.b").assertExists()
        compose.onNodeWithText("Enter a package name").assertExists()
    }

    @Test
    fun `delete confirmation names the app`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                NotificationRulesScreen(
                    state = NotificationRulesUiState(pendingDelete = row),
                    onBack = {},
                    callbacks = object : NotificationRulesCallbacks {},
                )
            }
        }
        compose.onNodeWithText("This rule for Alpha will be removed from this phone.").assertExists()
    }
}
