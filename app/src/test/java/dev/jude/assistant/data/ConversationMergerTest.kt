package dev.jude.assistant.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.toEntity
import dev.jude.assistant.data.db.toMessageEntities
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationMergerTest {

    private lateinit var database: JudeDatabase
    private lateinit var merger: ConversationMerger

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, JudeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        merger = ConversationMerger(database, database.conversationDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun local(
        id: String = "conv-a",
        updatedAt: Long = 10L,
        usage: TurnUsage = TurnUsage(),
        titleOverride: String? = "My name",
        pinned: Boolean = true,
    ) = Conversation(
        id = id,
        title = "Local",
        updatedAt = updatedAt,
        messages = listOf(
            StoredMessage(fromUser = true, text = "question"),
            StoredMessage(fromUser = false, text = "answer"),
        ),
        costUsd = usage.costUsd,
        inputTokens = usage.inputTokens,
        outputTokens = usage.outputTokens,
        cachedInputTokens = usage.cachedInputTokens,
        titleOverride = titleOverride,
        pinned = pinned,
    )

    private suspend fun store(conversation: Conversation) {
        database.conversationDao().insertConversation(conversation.toEntity())
        database.messageDao().insertMessages(conversation.toMessageEntities())
    }

    @Test
    fun `a merge keeps exactly the rows the backend returned`() = runTest {
        val remote = Conversation(
            id = "conv-long",
            title = "Backend",
            updatedAt = 20L,
            messages = (0 until 205).map { index ->
                StoredMessage(fromUser = index % 2 == 0, text = "m$index")
            },
        )

        assertTrue(merger.merge(listOf(remote)))

        val stored = database.conversationDao().load("conv-long")
        val texts = stored?.messages?.sortedBy { it.position }?.map { it.text }
        assertEquals(205, texts?.size)
        assertEquals("m0", texts?.first())
        assertEquals("m204", texts?.last())
    }

    @Test
    fun `a newer remote transcript replaces the turns and keeps local intent`() = runTest {
        store(local(updatedAt = 10L))
        val remote = Conversation(
            id = "conv-a",
            title = "Remote title",
            updatedAt = 20L,
            messages = listOf(StoredMessage(fromUser = true, text = "remote question")),
        )

        val changed = merger.merge(listOf(remote))

        assertTrue(changed)
        val stored = database.conversationDao().load("conv-a")
        assertEquals("Remote title", stored?.conversation?.title)
        assertEquals("My name", stored?.conversation?.titleOverride)
        assertTrue(stored?.conversation?.pinned == true)
        assertEquals(listOf("remote question"), stored?.messages?.map { it.text })
    }

    @Test
    fun `a newer remote usage aggregate updates without dropping the transcript`() = runTest {
        store(local(updatedAt = 10L, usage = TurnUsage(inputTokens = 10L)))
        val remote = local(updatedAt = 10L, usage = TurnUsage(inputTokens = 99L))

        val changed = merger.merge(listOf(remote))

        assertTrue(changed)
        val stored = database.conversationDao().load("conv-a")
        assertEquals(99L, stored?.conversation?.inputTokens)
        assertEquals(listOf("question", "answer"), stored?.messages?.map { it.text })
    }

    @Test
    fun `an older remote snapshot changes nothing`() = runTest {
        store(local(updatedAt = 20L))
        val remote = local(updatedAt = 10L, usage = TurnUsage())

        val changed = merger.merge(listOf(remote))

        assertFalse(changed)
        assertEquals("Local", database.conversationDao().load("conv-a")?.conversation?.title)
    }

    @Test
    fun `a remote stub is not brought back`() = runTest {
        val remote = Conversation(
            id = "conv-stub",
            title = ConversationPolicy.INITIAL_TITLE,
            updatedAt = 30L,
            messages = emptyList(),
        )

        assertFalse(merger.merge(listOf(remote)))
        assertEquals(null, database.conversationDao().load("conv-stub"))
    }
}
