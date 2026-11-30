package dev.jude.assistant.ui.conversations

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import dev.jude.assistant.backend.KnowledgeSnapshot
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.NoteDto
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val rows = listOf(
        ChatsRow("a", "Budget review", "3 messages · 14:05", active = true, pinned = false),
        ChatsRow("b", "Trip planning", "1 message · Nov 12", active = false, pinned = true),
    )

    @Test
    fun `chat rows render their titles and times`() {
        setScreen(ConversationsScreenState(chats = ChatsUiState(rows = rows)))

        compose.onNodeWithText("Budget review").assertExists()
        compose.onNodeWithText("3 messages · 14:05").assertExists()
        compose.onNodeWithText("Trip planning").assertExists()
        compose.onNodeWithText("RECENT").assertExists()
        compose.onNodeWithText("Active").assertExists()
        compose.onNodeWithText("Pinned").assertExists()
    }

    @Test
    fun `the visible rows follow the filtered state`() {
        setScreen(
            ConversationsScreenState(
                chats = ChatsUiState(
                    rows = rows.filter { it.title.contains("Trip") },
                    query = "trip",
                ),
            ),
        )

        compose.onNodeWithText("Trip planning").assertExists()
        compose.onNodeWithText("Budget review").assertDoesNotExist()
        compose.onNodeWithText("RESULTS").assertExists()
    }

    @Test
    fun `typing in the search field reports the query`() {
        var typed = ""
        setScreen(
            state = ConversationsScreenState(chats = ChatsUiState(rows = rows)),
            actions = ConversationsActions(chats = ChatsActions(changeQuery = { typed = it })),
        )

        compose.onNode(hasSetTextAction()).performTextInput("trip")

        assertEquals("trip", typed)
    }

    @Test
    fun `an empty list shows the empty state`() {
        setScreen(ConversationsScreenState(chats = ChatsUiState()))

        compose.onNodeWithText("No conversations yet").assertExists()
        compose.onNodeWithText("Start a conversation and it will appear here.").assertExists()
    }

    @Test
    fun `tapping a row emits the conversation id`() {
        var opened: String? = null
        setScreen(
            state = ConversationsScreenState(chats = ChatsUiState(rows = rows)),
            actions = ConversationsActions(
                chats = ChatsActions(openConversation = { opened = it }),
            ),
        )

        compose.onNodeWithText("Budget review").performClick()

        assertEquals("a", opened)
    }

    @Test
    fun `the knowledge tab renders its sections`() {
        val snapshot = KnowledgeSnapshot(
            memories = listOf(MemoryDto(key = "home", value = "Lisbon", updatedAt = "")),
            notes = listOf(NoteDto(title = "Trip plan", body = "Ferry at nine", updatedAt = "")),
            lists = listOf(
                ListDto(name = "Groceries", items = listOf(ListItemDto(id = 1, text = "Milk"))),
            ),
        )
        setScreen(
            ConversationsScreenState(
                tab = ConversationsTab.Knowledge,
                knowledge = KnowledgeUiState.Ready(snapshot = snapshot),
            ),
        )

        compose.onNodeWithText("MEMORIES").assertExists()
        compose.onNodeWithText("home").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("NOTES"))
        compose.onNodeWithText("Trip plan").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("LISTS"))
        compose.onNodeWithText("Groceries").assertExists()
    }

    @Test
    fun `the knowledge tab renders reminder and timer sections`() {
        setScreen(
            ConversationsScreenState(
                tab = ConversationsTab.Knowledge,
                knowledge = KnowledgeUiState.Ready(snapshot = KnowledgeSnapshot()),
                reminders = RemindersUiState(
                    rows = listOf(
                        ReminderRow(
                            id = 1,
                            title = "Call landlord",
                            subtitle = "Task · today 17:00",
                            done = false,
                            bucket = ReminderBucket.Today,
                        ),
                    ),
                    timers = listOf(TimerRow(id = 2, title = "Focus", subtitle = "Timer · 11:00")),
                    total = 1,
                    open = 1,
                ),
            ),
        )

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("REMINDERS & TASKS"))
        compose.onNodeWithText("Call landlord").assertExists()
        compose.onNodeWithText("Task · today 17:00").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("TIMERS"))
        compose.onNodeWithText("Focus").assertExists()
    }

    @Test
    fun `deleting a reminder reaches the callback`() {
        var deleted: ReminderRow? = null
        setScreen(
            state = ConversationsScreenState(
                tab = ConversationsTab.Knowledge,
                knowledge = KnowledgeUiState.Ready(snapshot = KnowledgeSnapshot()),
                reminders = RemindersUiState(
                    rows = listOf(
                        ReminderRow(
                            id = 7,
                            title = "Call landlord",
                            subtitle = "Reminder · today 17:00",
                            done = false,
                            bucket = ReminderBucket.Today,
                        ),
                    ),
                    total = 1,
                    open = 1,
                ),
            ),
            actions = ConversationsActions(
                reminders = RemindersActions(delete = { deleted = it }),
            ),
        )

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("REMINDERS & TASKS"))
        compose.onNodeWithText("Delete").performClick()

        assertEquals(7L, deleted?.id)
    }

    @Test
    fun `empty reminder and timer sections show their empty states`() {
        setScreen(
            ConversationsScreenState(
                tab = ConversationsTab.Knowledge,
                knowledge = KnowledgeUiState.Ready(snapshot = KnowledgeSnapshot()),
            ),
        )

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("REMINDERS & TASKS"))
        compose.onNodeWithText("No reminders or tasks.").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("TIMERS"))
        compose.onNodeWithText("No running timers.").assertExists()
    }

    private fun setScreen(
        state: ConversationsScreenState,
        actions: ConversationsActions = ConversationsActions(),
    ) {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConversationsScreen(state = state, actions = actions)
            }
        }
    }
}
