package dev.jude.assistant.ui.conversations

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.ConversationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var context: Context

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `pinned rows come first and each group stays newest first`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(
                conversation("old", "Old thread", 10),
                conversation("new", "New thread", 30),
                conversation("pinned", "Pinned thread", 5).copy(pinned = true),
            )
            active = conversations.first { it.id == "new" }
        }
        val viewModel = ChatsViewModel(FakeRepository(gateway), gateway, context)

        viewModel.refresh()
        advanceUntilIdle()

        val rows = viewModel.state.value.rows
        assertEquals(listOf("pinned", "new", "old"), rows.map { it.id })
        assertTrue(rows.first().pinned)
        assertTrue(rows.first { it.id == "new" }.active)
        assertTrue(rows.first { it.id == "new" }.subtitle.contains("1 message"))
    }

    @Test
    fun `search filters titles after the debounce`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(
                conversation("budget", "Budget review", 20),
                conversation("trip", "Trip planning", 10),
            )
            active = conversations.first()
        }
        val viewModel = ChatsViewModel(FakeRepository(gateway), gateway, context)
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.setQuery("budget")
        assertEquals("budget", viewModel.state.value.query)
        assertEquals(2, viewModel.state.value.rows.size)
        advanceUntilIdle()

        assertEquals(listOf("budget"), viewModel.state.value.rows.map { it.id })
    }

    @Test
    fun `rename stores an override and shows the new title`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(conversation("a", "Original", 10))
            active = conversations.first()
        }
        val repository = FakeRepository(gateway)
        val viewModel = ChatsViewModel(repository, gateway, context)
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.openActions(viewModel.state.value.rows.first())
        viewModel.requestRename(checkNotNull(viewModel.state.value.actionSheet))
        viewModel.changeRename("Renamed")
        viewModel.confirmRename()
        advanceUntilIdle()

        assertEquals("Renamed", repository.overrides["a"])
        assertEquals("Renamed", viewModel.state.value.rows.first().title)
        assertNull(viewModel.state.value.rename)
    }

    @Test
    fun `delete removes the row and asks the gateway`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(
                conversation("active", "Active", 20),
                conversation("other", "Other", 10),
            )
            active = conversations.first()
        }
        val viewModel = ChatsViewModel(FakeRepository(gateway), gateway, context)
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.openActions(viewModel.state.value.rows.first { it.id == "other" })
        viewModel.requestDelete(checkNotNull(viewModel.state.value.actionSheet))
        viewModel.confirmDelete()
        advanceUntilIdle()

        assertEquals(listOf("other"), gateway.deleted)
        assertEquals(listOf("active"), viewModel.state.value.rows.map { it.id })
    }

    @Test
    fun `entry prunes untouched threads with a null keep id`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(
                conversation("kept", "Kept", 20),
                conversation("stale", "New conversation", 10, messages = 0),
            )
            active = conversations.first()
        }
        val repository = FakeRepository(gateway)
        val viewModel = ChatsViewModel(repository, gateway, context)

        viewModel.refresh()
        advanceUntilIdle()

        assertNull(repository.prunedKeep)
        assertEquals(1, repository.pruneCount)
        assertEquals(listOf("kept"), viewModel.state.value.rows.map { it.id })
    }

    @Test
    fun `a backend pull replaces the stale local list`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(conversation("local", "Local copy", 10))
            active = conversations.first()
            pullResult = true
            onPull = {
                conversations = listOf(conversation("remote", "Backend copy", 50))
            }
        }
        val viewModel = ChatsViewModel(FakeRepository(gateway), gateway, context)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(listOf("remote"), viewModel.state.value.rows.map { it.id })
        assertEquals("Backend copy", viewModel.state.value.rows.first().title)
    }

    @Test
    fun `the backend's title is adopted unless it was renamed here`() = runTest(dispatcher.scheduler) {
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(conversation("a", "Untitled", 10))
            active = conversations.first()
            titlesResult = true
            onSyncTitles = {
                conversations = listOf(conversation("a", "Trip to Lisbon", 10))
            }
        }
        val viewModel = ChatsViewModel(FakeRepository(gateway), gateway, context)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("Trip to Lisbon", viewModel.state.value.rows.first().title)
    }

    @Test
    fun `new conversation reuses an untouched active thread`() = runTest(dispatcher.scheduler) {
        val untouched = conversation("untouched", "New conversation", 10, messages = 0)
        val gateway = FakeChatsGateway().apply {
            conversations = listOf(untouched)
            active = untouched
        }
        val repository = FakeRepository(gateway)
        val viewModel = ChatsViewModel(repository, gateway, context)

        viewModel.newConversation()
        advanceUntilIdle()

        assertEquals(0, repository.created)
        assertEquals("untouched", viewModel.state.value.openConversationId)
    }

    private fun conversation(
        id: String,
        title: String,
        updatedAt: Long,
        messages: Int = 1,
    ): Conversation = Conversation(
        id = id,
        title = title,
        updatedAt = updatedAt,
        messages = List(messages) { index -> StoredMessage(fromUser = index % 2 == 0, text = "turn $index") },
    )

    private class FakeChatsGateway : ChatsGateway {
        var conversations: List<Conversation> = emptyList()
        var active: Conversation = Conversation("active", "Active", 0, emptyList())
        var drafts: Map<String, String> = emptyMap()
        var pullResult = false
        var titlesResult = false
        var onPull: () -> Unit = {}
        var onSyncTitles: () -> Unit = {}
        val deleted = mutableListOf<String>()

        override suspend fun summaries(): List<ConversationSummary> = conversations.map { conversation ->
            ConversationSummary(
                id = conversation.id,
                title = conversation.title,
                titleOverride = conversation.titleOverride,
                updatedAt = conversation.updatedAt,
                pinned = conversation.pinned,
                rowCount = conversation.messages.size,
                turnCount = conversation.messages.count { it.chip == null },
            )
        }

        override suspend fun conversation(conversationId: String): Conversation? =
            conversations.firstOrNull { it.id == conversationId }

        override suspend fun active(): Conversation = active

        override suspend fun activeId(): String = active.id

        override suspend fun draft(conversationId: String): String? = drafts[conversationId]

        override suspend fun pull(): Boolean {
            onPull()
            return pullResult
        }

        override suspend fun syncTitles(): Boolean {
            onSyncTitles()
            return titlesResult
        }

        override suspend fun delete(conversationId: String): Boolean {
            deleted += conversationId
            conversations = conversations.filterNot { it.id == conversationId }
            return true
        }

        override suspend fun setPinned(conversationId: String, pinned: Boolean) {
            conversations = conversations.map { conversation ->
                if (conversation.id == conversationId) {
                    conversation.copy(pinned = pinned)
                } else {
                    conversation
                }
            }
        }
    }

    private class FakeRepository(private val gateway: FakeChatsGateway) : ConversationRepository {
        var prunedKeep: String? = "not-called"
        var pruneCount = 0
        var created = 0
        val overrides = mutableMapOf<String, String?>()

        override fun observeAll(): Flow<List<Conversation>> = flowOf(gateway.conversations)

        override fun observeSummaries(): Flow<List<ConversationSummary>> = flow {
            emit(gateway.summaries())
        }

        override fun observe(id: String): Flow<Conversation?> =
            flowOf(gateway.conversations.firstOrNull { it.id == id })

        override fun observeActive(): Flow<Conversation> = flowOf(gateway.active)

        override suspend fun activeId(): String = gateway.active.id

        override suspend fun select(id: String): Conversation? =
            gateway.conversations.firstOrNull { it.id == id }

        override suspend fun create(): Conversation {
            created++
            val conversation = Conversation(
                id = "created-$created",
                title = "New conversation",
                updatedAt = 100L + created,
                messages = emptyList(),
            )
            gateway.conversations = gateway.conversations + conversation
            gateway.active = conversation
            return conversation
        }

        override suspend fun appendUser(
            conversationId: String,
            text: String,
            attachment: AttachmentMeta?,
            requestId: String,
        ): Conversation = throw UnsupportedOperationException("unused")

        override suspend fun appendChip(
            conversationId: String,
            text: String,
            ok: Boolean,
            detailJson: String?,
            conversationIdLink: String?,
        ): Conversation = throw UnsupportedOperationException("unused")

        override suspend fun upsertAssistant(
            conversationId: String,
            text: String,
            usage: TurnUsage?,
            cardsJson: String?,
        ): Conversation = throw UnsupportedOperationException("unused")

        override suspend fun replaceAssistant(
            conversationId: String,
            ordinalFromEnd: Int,
            text: String,
            usage: TurnUsage?,
            cardsJson: String?,
        ): Conversation? = throw UnsupportedOperationException("unused")

        override suspend fun setDelivery(
            conversationId: String,
            requestId: String,
            delivery: MessageDelivery?,
            error: String?,
        ): Conversation? = throw UnsupportedOperationException("unused")

        override suspend fun addUsage(conversationId: String, usage: TurnUsage) = Unit

        override suspend fun setAttachmentId(conversationId: String, attachmentId: String): Conversation? =
            throw UnsupportedOperationException("unused")

        override suspend fun pruneEmpty(keepId: String?): Int {
            prunedKeep = keepId
            pruneCount++
            val removed = gateway.conversations.filter { it.id != keepId && it.messages.isEmpty() }
            gateway.conversations = gateway.conversations - removed.toSet()
            return removed.size
        }

        override suspend fun push(conversation: Conversation) = Unit

        override suspend fun draft(conversationId: String): String =
            gateway.draft(conversationId).orEmpty()

        override suspend fun saveDraft(conversationId: String, text: String) = Unit

        override suspend fun setTitleOverride(conversationId: String, title: String?) {
            overrides[conversationId] = title
            val clean = title?.trim().orEmpty()
            val updated = gateway.conversations.map { conversation ->
                if (conversation.id == conversationId) {
                    conversation.copy(titleOverride = clean.takeIf { it.isNotEmpty() })
                } else {
                    conversation
                }
            }
            gateway.conversations = updated
        }

        override suspend fun ensureConversation(id: String, title: String): Conversation? = null

        override suspend fun delete(id: String): Boolean {
            if (id == gateway.active.id) return false
            val remaining = gateway.conversations.filterNot { it.id == id }
            if (remaining.size == gateway.conversations.size) return false
            gateway.conversations = remaining
            return true
        }

        override suspend fun setPinned(id: String, pinned: Boolean) {
            gateway.conversations = gateway.conversations.map { conversation ->
                if (conversation.id == id) conversation.copy(pinned = pinned) else conversation
            }
        }

        override suspend fun insertAssistantAfter(
            conversationId: String,
            requestId: String,
            text: String,
            usage: TurnUsage?,
        ): Conversation? = null

        override suspend fun updateTitle(conversationId: String, title: String): Conversation? {
            var updated: Conversation? = null
            gateway.conversations = gateway.conversations.map { conversation ->
                if (conversation.id == conversationId) {
                    conversation.copy(title = title).also { updated = it }
                } else {
                    conversation
                }
            }
            return updated
        }
    }
}
