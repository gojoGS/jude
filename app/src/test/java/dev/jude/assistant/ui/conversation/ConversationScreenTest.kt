package dev.jude.assistant.ui.conversation

import android.app.Activity
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `empty state shows the greeting and the hint`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(greeting = Greeting.EVENING),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithText("Good evening.").assertIsDisplayed()
        compose.onNodeWithText("Tap the orb, or swipe up to type.").assertIsDisplayed()
    }

    @Test
    fun `transcript renders user, assistant, and chip rows`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(
                        rows = listOf(
                            TranscriptRow.User(id = 0, text = "Turn on the light"),
                            TranscriptRow.Assistant(id = 1, text = "It is on."),
                            TranscriptRow.Chip(id = 2, text = "Opened the lights", ok = true),
                        ),
                    ),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithText("Turn on the light").assertIsDisplayed()
        compose.onNodeWithText("It is on.").assertIsDisplayed()
        compose.onNodeWithText("Opened the lights").assertIsDisplayed()
    }

    @Test
    fun `streaming bubble shows the accumulated text`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(
                        rows = listOf(TranscriptRow.User(id = 0, text = "Tell me a story")),
                        streaming = StreamingReply(text = "Once upon a time"),
                    ),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithText("Once upon a time").assertIsDisplayed()
    }

    @Test
    fun `composer shows the draft and sends it through the actions`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(textMode = true, composerText = "Hello Jude"),
                    actions = actions,
                )
            }
        }
        compose.onNodeWithText("Hello Jude").assertIsDisplayed()
        compose.onNodeWithTag(SEND_TAG).performClick()
        assertEquals("Hello Jude", actions.sent)
    }

    @Test
    fun `send is disabled while a turn is running`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(
                        textMode = true,
                        composerText = "Second question",
                        assistantState = AssistantState.THINKING,
                    ),
                    actions = actions,
                )
            }
        }
        compose.onNodeWithTag(SEND_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(SEND_TAG).performClick()
        assertNull(actions.sent)
    }

    @Test
    fun `confirmation sheet reports allow`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(confirmation = confirmation()),
                    actions = actions,
                )
            }
        }
        compose.onNodeWithText("Call Mom").assertIsDisplayed()
        compose.onNodeWithText("Allow").performClick()
        assertEquals(true, actions.confirmed)
    }

    @Test
    fun `confirmation sheet reports cancel`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(confirmation = confirmation()),
                    actions = actions,
                )
            }
        }
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(false, actions.confirmed)
    }

    @Test
    fun `offline probe swaps the idle hint`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(backendReachable = false),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithText("Server offline · tap to type").assertIsDisplayed()
    }

    @Test
    fun `the attach menu offers screen, camera, and file`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(textMode = true),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithTag(ATTACH_MENU_TAG).assertExists().assertIsDisplayed()
        compose.onNodeWithTag(ATTACH_READ_SCREEN_TAG).assertDoesNotExist()

        compose.onNodeWithTag(ATTACH_MENU_TAG).performClick()

        compose.onNodeWithTag(ATTACH_READ_SCREEN_TAG).assertExists().assertIsDisplayed()
        compose.onNodeWithText("Read the screen").assertIsDisplayed()
        compose.onNodeWithTag(ATTACH_PHOTO_TAG).assertExists().assertIsDisplayed()
        compose.onNodeWithTag(ATTACH_FILE_TAG).assertExists().assertIsDisplayed()
    }

    @Test
    fun `the attach menu items report their taps`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(textMode = true),
                    actions = actions,
                )
            }
        }

        compose.onNodeWithTag(ATTACH_MENU_TAG).performClick()
        compose.onNodeWithTag(ATTACH_READ_SCREEN_TAG).performClick()
        assertEquals(1, actions.screenshotReads)

        compose.onNodeWithTag(ATTACH_MENU_TAG).performClick()
        compose.onNodeWithTag(ATTACH_PHOTO_TAG).performClick()
        assertEquals(1, actions.photoReads)

        compose.onNodeWithTag(ATTACH_MENU_TAG).performClick()
        compose.onNodeWithTag(ATTACH_FILE_TAG).performClick()
        assertEquals(1, actions.fileChoices)
    }

    @Test
    fun `the old read screen buttons are gone`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(textMode = true, readScreenAvailable = true),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithText("Read screen").assertDoesNotExist()
        compose.onNodeWithText("Read screen (screenshot)").assertDoesNotExist()
    }

    @Test
    fun `screen banner shows the app and its stop action clears the capture`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(screenLabel = "Chrome"),
                    actions = actions,
                )
            }
        }
        compose.onNodeWithText("Screen text from Chrome · one turn · not saved").assertIsDisplayed()
        compose.onNodeWithContentDescription("Dismiss screen text").performClick()
        assertEquals(1, actions.clearScreenCount)
    }

    @Test
    fun `back during a listening turn stops the mic without crashing`() {
        val actions = RecordingActions()
        lateinit var dispatcher: androidx.activity.OnBackPressedDispatcher
        compose.setContent {
            dispatcher = checkNotNull(
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current,
            ).onBackPressedDispatcher
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(assistantState = AssistantState.LISTENING),
                    actions = actions,
                )
            }
        }
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.onNodeWithText("Tap to send").assertIsDisplayed()
        assertEquals(1, actions.stopListeningCount)
    }

    @Test
    fun `a memory suggestion chip accepts with one tap`() {
        val actions = RecordingActions()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(
                        suggestion = SuggestionChip(
                            id = 7L,
                            key = "sister's birthday",
                            value = "May 3",
                        ),
                    ),
                    actions = actions,
                )
            }
        }
        val label = "Remember \"sister's birthday: May 3\"?"
        compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText(label).performClick()
        assertEquals(7L to "Remembered \"sister's birthday: May 3\"", actions.acceptedSuggestion)
    }

    @Test
    fun `a stored remembered chip is inert`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationScreen(
                    state = ConversationScreenState(
                        rows = listOf(
                            TranscriptRow.Chip(
                                id = 0,
                                text = "Remembered \"sister's birthday: May 3\"",
                                ok = true,
                            ),
                        ),
                    ),
                    actions = RecordingActions(),
                )
            }
        }
        compose.onNodeWithText("Remembered \"sister's birthday: May 3\"")
            .assertIsDisplayed()
            .assertHasNoClickAction()
    }

    private fun confirmation() = ConfirmationRequest(
        title = "Call Mom",
        summary = "Jude will place this call for you.",
        kind = "Phone action",
    )

    /** Every screen command is a no-op except the ones a test asserts on. */
    private class RecordingActions : ConversationActions {

        var sent: String? = null
        var confirmed: Boolean? = null
        var acceptedSuggestion: Pair<Long, String>? = null
        var stopListeningCount = 0
        var clearScreenCount = 0
        var screenshotReads = 0
        var photoReads = 0
        var fileChoices = 0

        override fun send(text: String) {
            sent = text
        }

        override fun stop() = Unit

        override fun cancelTurn() = Unit

        override fun pauseResume() = Unit

        override fun toggleTextMode(): Boolean = true

        override fun setMode(text: Boolean) = Unit

        override fun startListening() = Unit

        override fun stopListening() {
            stopListeningCount++
        }

        override fun startDictation() = Unit

        override fun stopDictation() = Unit

        override fun chooseAttachment() {
            fileChoices++
        }

        override fun takePhoto() {
            photoReads++
        }

        override fun clearAttachment() = Unit

        override fun openAttachment(attachment: AttachmentMeta) = Unit

        override fun regenerate(messageId: Long) = Unit

        override fun openConversation(id: String) = Unit

        override fun retryQueued(requestId: String) = Unit

        override fun cancelQueued(requestId: String) = Unit

        override fun cancelTimer(id: Long) = Unit

        override fun openList() = Unit

        override fun openSettings() = Unit

        override fun shareTranscript() = Unit

        override fun confirm(allowed: Boolean) {
            confirmed = allowed
        }

        override fun dismissConfirmation() = Unit

        override fun clearScreen() {
            clearScreenCount++
        }

        override fun readScreen() = Unit

        override fun readScreenScreenshot() {
            screenshotReads++
        }

        override fun confirmReadScreen() = Unit

        override fun dismissReadScreen() = Unit

        override fun setComposer(text: String) = Unit

        override fun toggleChip(messageId: Long) = Unit

        override fun toggleAttachment(messageId: Long) = Unit

        override fun acceptMemorySuggestion(id: Long, rememberedText: String) {
            acceptedSuggestion = id to rememberedText
        }

        override fun editAsText() = Unit

        override fun newConversation() = Unit

        override fun orbTap() = Unit

        override fun dismissDevPanel() = Unit

        override fun devSpeak(text: String, language: String) = Unit

        override fun devLoopback(phrase: String, language: String) = Unit
    }
}
