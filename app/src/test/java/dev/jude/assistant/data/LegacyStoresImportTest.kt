package dev.jude.assistant.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationCodec
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.data.LocalJson
import dev.jude.assistant.data.db.AppStateEntity
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.toEntity
import dev.jude.assistant.data.db.toMessageEntities
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyStoresImportTest {

    private lateinit var context: Context
    private lateinit var database: JudeDatabase
    private lateinit var import: LegacyStoresImport

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        for (name in listOf("jude_conversations", "jude_conversation_meta", "jude_drafts", "jude_outbox")) {
            context.deleteSharedPreferences(name)
        }
        database = Room.inMemoryDatabaseBuilder(context, JudeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        import = LegacyStoresImport(context, database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `transcripts, selection, local names, and the queue move into Room once`() = runTest {
        seedConversation("a", title = "First", text = "hello")
        seedConversation("b", title = "Second", text = "there")
        setActive("a")
        seedMeta(titles = mapOf("a" to "Renamed"), pinned = setOf("a"))
        seedOutbox(OutboxEntry(id = "req-1", conversationId = "a", text = "queued"))

        import.ensureImported()

        val first = database.conversationDao().load("a")
        assertEquals("First", first?.conversation?.title)
        assertEquals("Renamed", first?.conversation?.titleOverride)
        assertTrue(first?.conversation?.pinned == true)
        assertEquals(listOf("hello"), first?.messages?.map { it.text })
        assertEquals("a", database.conversationDao().activeId())
        assertEquals(1, database.outboxDao().count())

        // The import is a one-way move: the old files are gone and a second call does nothing.
        assertTrue(prefValues("jude_conversations").isEmpty())
        assertTrue(prefValues("jude_conversation_meta").isEmpty())
        assertTrue(prefValues("jude_outbox").isEmpty())
        import.ensureImported()
        assertEquals(2, database.conversationDao().count())
        assertEquals(1, database.outboxDao().count())
    }

    @Test
    fun `an existing database is never overwritten by a retried import`() = runTest {
        val existing = Conversation(
            id = "a",
            title = "Already here",
            updatedAt = 5L,
            messages = listOf(StoredMessage(fromUser = true, text = "kept")),
        )
        database.conversationDao().insertConversation(existing.toEntity())
        database.messageDao().insertMessages(existing.toMessageEntities())
        database.conversationDao().putAppState(AppStateEntity(activeConversationId = "a"))

        seedConversation("a", title = "Stale", text = "from prefs")
        seedOutbox(OutboxEntry(id = "req-9", conversationId = "a", text = "queued"))

        import.ensureImported()

        val stored = database.conversationDao().load("a")
        assertEquals("Already here", stored?.conversation?.title)
        assertEquals(listOf("kept"), stored?.messages?.map { it.text })
        // The queue half still moves, because it had not been imported yet.
        assertEquals(1, database.outboxDao().count())
        assertTrue(prefValues("jude_outbox").isEmpty())
    }

    @Test
    fun `a fresh install with no legacy files imports nothing`() = runTest {
        import.ensureImported()

        assertEquals(0, database.conversationDao().count())
        assertNull(database.conversationDao().activeId())
        assertFalse(prefValues("jude_conversations").isNotEmpty())
    }

    private fun seedConversation(id: String, title: String, text: String) {
        val conversation = Conversation(
            id = id,
            title = title,
            updatedAt = 10L,
            messages = listOf(StoredMessage(fromUser = true, text = text)),
        )
        context.getSharedPreferences("jude_conversations", Context.MODE_PRIVATE)
            .edit()
            .putString(ConversationCodec.conversationKey(id), ConversationCodec.encode(conversation))
            .commit()
    }

    private fun setActive(id: String) {
        context.getSharedPreferences("jude_conversations", Context.MODE_PRIVATE)
            .edit()
            .putString(ConversationCodec.KEY_ACTIVE, id)
            .commit()
    }

    private fun seedMeta(titles: Map<String, String>, pinned: Set<String>) {
        context.getSharedPreferences("jude_conversation_meta", Context.MODE_PRIVATE)
            .edit()
            .putString(
                "titles",
                LocalJson.encode(MapSerializer(String.serializer(), String.serializer()), titles),
            )
            .putStringSet("pinned", pinned)
            .commit()
    }

    private fun seedOutbox(entry: OutboxEntry) {
        context.getSharedPreferences("jude_outbox", Context.MODE_PRIVATE)
            .edit()
            .putString("entries", LocalJson.encodeEach(OutboxEntry.serializer(), listOf(entry)))
            .commit()
    }

    private fun prefValues(name: String): Map<String, *> =
        context.getSharedPreferences(name, Context.MODE_PRIVATE).all
}
