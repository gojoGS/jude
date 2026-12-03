package dev.jude.assistant.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.toEntity
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConversationRepositoryTest {

    private lateinit var context: Context
    private lateinit var database: JudeDatabase
    private lateinit var pusher: RecordingPusher
    private lateinit var repository: RoomConversationRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        for (name in listOf("jude_conversations", "jude_conversation_meta", "jude_drafts", "jude_outbox")) {
            context.deleteSharedPreferences(name)
        }
        database = Room.inMemoryDatabaseBuilder(context, JudeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        pusher = RecordingPusher()
        repository = RoomConversationRepository(
            context,
            database,
            LegacyStoresImport(context, database),
            pusher,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `create stores a conversation and makes it active`() = runTest {
        val created = repository.create()

        val all = repository.observeAll().first()
        assertTrue(all.any { it.id == created.id })
        assertEquals(created.id, repository.activeId())
        assertEquals(created.id, repository.observeActive().first().id)
    }

    @Test
    fun `an empty store gets an initial conversation on the first read`() = runTest {
        val active = repository.observeActive().first()

        assertTrue(active.id.isNotBlank())
        assertEquals(ConversationPolicy.INITIAL_TITLE, active.title)
        assertEquals(active.id, repository.activeId())
    }

    @Test
    fun `appendUser emits growing transcripts in order and titles the thread`() = runTest(timeout = 10.seconds) {
        val conversation = repository.create()

        repository.appendUser(conversation.id, "first", null, "req-1")
        repository.appendUser(conversation.id, "second", null, "req-2")

        val stored = repository.observe(conversation.id).first()
        assertNotNull(stored)
        assertEquals(listOf("first", "second"), stored!!.messages.map { it.text })
        assertEquals("first", stored.title)
    }

    @Test
    fun `summaries carry the counts the list draws without loading the transcript`() = runTest(timeout = 10.seconds) {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "first", null, "req-1")
        repository.upsertAssistant(conversation.id, "reply", null, null)
        repository.appendChip(conversation.id, "Timer set", true, null, null)

        val summary = repository.observeSummaries().first().single { it.id == conversation.id }

        assertEquals(conversation.id, summary.id)
        assertEquals(3, summary.rowCount)
        // The chip is a row but not a turn; the subtitle counts turns only.
        assertEquals(2, summary.turnCount)
        assertTrue(summary.hasRows)
        assertEquals("first", summary.title)
    }

    @Test
    fun `a thread with no rows is summarised as empty`() = runTest {
        val conversation = repository.create()

        val summary = repository.observeSummaries().first().single { it.id == conversation.id }

        assertEquals(0, summary.rowCount)
        assertEquals(false, summary.hasRows)
    }

    @Test
    fun `appending past the old depth limit deletes nothing locally`() = runTest(timeout = 20.seconds) {
        val conversation = repository.create()
        val seeded = (0 until 200).map { index ->
            StoredMessage(fromUser = index % 2 == 0, text = "seed $index")
        }
        database.withTransaction {
            database.messageDao().insertMessages(
                seeded.mapIndexed { index, message ->
                    message.toEntity(conversation.id, index.toLong())
                },
            )
        }

        repeat(5) { index ->
            repository.appendUser(conversation.id, "new $index", null, "req-$index")
        }

        val stored = repository.observe(conversation.id).first()
        assertEquals(205, stored?.messages?.size)
        assertEquals("seed 0", stored?.messages?.first()?.text)
    }

    @Test
    fun `observeAll emits again after a mutation`() = runTest(timeout = 10.seconds) {
        repository.observeAll().first()
        val created = repository.create()

        val latest = withContext(Dispatchers.Default.limitedParallelism(1)) {
            withTimeout(5.seconds) {
                repository.observeAll().first { rows -> rows.any { it.id == created.id } }
            }
        }

        assertTrue(latest.any { it.id == created.id })
    }

    @Test
    fun `upsertAssistant replaces the trailing reply without appending`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "hello", null, "req-1")

        val first = repository.upsertAssistant(conversation.id, "one", TurnUsage(), null)
        val second = repository.upsertAssistant(conversation.id, "two", TurnUsage(), null)

        assertTrue(second.updatedAt >= first.updatedAt)
        assertEquals(2, second.messages.size)
        assertEquals("two", second.messages.last().text)
        assertFalse(second.messages.last().fromUser)
    }

    @Test
    fun `a chip approved during the turn stays above the reply that followed it`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "file the bug", null, "req-1")
        repository.appendChip(conversation.id, "Allowed · Badge missing", true, null, null)

        val updated = repository.upsertAssistant(conversation.id, "Filed bug #78.", null, null)

        val messages = updated.messages
        assertEquals("file the bug", messages[0].text)
        assertEquals("Allowed · Badge missing", messages[1].chip?.text)
        assertEquals("Filed bug #78.", messages[2].text)
        assertNull(messages[2].chip)
    }

    @Test
    fun `replaceAssistant rewrites the last assistant turn without appending`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "hello", null, "req-1")
        repository.upsertAssistant(conversation.id, "first answer", null, null)

        val replaced = repository.replaceAssistant(conversation.id, 0, "second answer", null, null)

        val updated = checkNotNull(replaced)
        assertEquals(2, updated.messages.size)
        assertEquals("second answer", updated.messages.last().text)
    }

    @Test
    fun `replaceAssistant returns null when there is no assistant turn`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "hello", null, "req-1")

        assertNull(repository.replaceAssistant(conversation.id, 0, "answer", null, null))
    }

    @Test
    fun `appendChip persists the chip in the transcript`() = runTest {
        val conversation = repository.create()
        val detail = ActionDetail(
            kind = "app",
            summary = "Opened the garage",
            fields = listOf(DetailFact("Package", "dev.jude.assistant")),
        )

        val updated = repository.appendChip(
            conversation.id,
            "Opened the garage",
            ok = true,
            detailJson = ActionDetailJson.encode(detail),
        )

        val chip = updated.messages.last().chip
        assertEquals("Opened the garage", chip?.text)
        assertTrue(chip?.ok == true)
        assertEquals(detail, chip?.detail)
    }

    @Test
    fun `setDelivery marks the matching request and ignores a missing one`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "queued", null, "req-42")

        val failed = repository.setDelivery(conversation.id, "req-42", MessageDelivery.FAILED, "offline")

        assertEquals(MessageDelivery.FAILED, failed?.messages?.last()?.delivery)
        assertEquals("offline", failed?.messages?.last()?.deliveryError)
        assertNull(repository.setDelivery(conversation.id, "req-404", MessageDelivery.WAITING, null))
    }

    @Test
    fun `insertAssistantAfter keeps each answer next to its question`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "first", null, "req-1")
        repository.appendUser(conversation.id, "second", null, "req-2")

        val updated = repository.insertAssistantAfter(conversation.id, "req-1", "answer one", null)

        val messages = checkNotNull(updated).messages
        assertEquals(listOf("first", "answer one", "second"), messages.map { it.text })
    }

    @Test
    fun `attachment id is recorded on the newest upload`() = runTest {
        val conversation = repository.create()
        val attachment = dev.jude.assistant.conversation.AttachmentMeta(name = "scan.pdf", mime = "application/pdf", size = 12L)
        repository.appendUser(conversation.id, "", attachment, "req-1")

        val updated = repository.setAttachmentId(conversation.id, "file-9")

        assertEquals("file-9", updated?.messages?.last()?.attachment?.id)
    }

    @Test
    fun `pruneEmpty drops untouched conversations but keeps the protected one and drafts`() = runTest {
        val kept = repository.create()
        repository.create()
        val drafted = repository.create()
        repository.saveDraft(drafted.id, "half typed")
        assertEquals("half typed", repository.draft(drafted.id))

        val removed = repository.pruneEmpty(kept.id)

        // The seeded conversation and the one created without a draft both go.
        assertEquals(2, removed)
        val ids = repository.observeAll().first().map { it.id }.toSet()
        assertEquals(setOf(kept.id, drafted.id), ids)
        assertTrue(repository.activeId() in ids)
    }

    @Test
    fun `drafts round-trip per conversation and do not leak`() = runTest {
        repository.saveDraft("conv-a", "first draft")
        repository.saveDraft("conv-b", "second draft")

        assertEquals("first draft", repository.draft("conv-a"))
        assertEquals("second draft", repository.draft("conv-b"))

        repository.saveDraft("conv-a", "")

        assertEquals("", repository.draft("conv-a"))
        assertEquals("second draft", repository.draft("conv-b"))
    }

    @Test
    fun `select ignores an unknown id and switches to a known one`() = runTest {
        val first = repository.create()
        val second = repository.create()

        assertNull(repository.select("conv-missing"))
        assertEquals(second.id, repository.activeId())

        repository.select(first.id)
        assertEquals(first.id, repository.activeId())
    }

    @Test
    fun `delete refuses the active conversation and removes another`() = runTest {
        val first = repository.create()
        val second = repository.create()

        assertFalse(repository.delete(second.id))
        assertTrue(repository.delete(first.id))
        assertEquals(second.id, repository.activeId())
        assertNull(repository.observe(first.id).first())
        assertTrue(pusher.deleted.contains(first.id))
    }

    @Test
    fun `ensureConversation creates a named thread without selecting it`() = runTest {
        val active = repository.observeActive().first()

        val created = repository.ensureConversation("conv-automation", "Morning run")
        val again = repository.ensureConversation("conv-automation", "Different title")

        assertEquals("conv-automation", created?.id)
        assertEquals("Morning run", created?.titleOverride)
        assertEquals(created, again)
        assertEquals(active.id, repository.activeId())
    }

    @Test
    fun `updateTitle rewrites the title without dropping the transcript`() = runTest {
        val conversation = repository.create()
        repository.appendUser(conversation.id, "keep me", null, "req-1")
        repository.upsertAssistant(conversation.id, "kept answer", null, null)

        val updated = repository.updateTitle(conversation.id, "Synced title")

        assertEquals("Synced title", updated?.title)
        val stored = repository.observe(conversation.id).first()
        assertEquals(listOf("keep me", "kept answer"), stored?.messages?.map { it.text })
    }

    @Test
    fun `pins and title overrides survive a read`() = runTest {
        val conversation = repository.create()

        repository.setPinned(conversation.id, true)
        repository.setTitleOverride(conversation.id, "Garage plan")

        val stored = repository.observe(conversation.id).first()
        assertTrue(stored?.pinned == true)
        assertEquals("Garage plan", stored?.titleOverride)

        repository.setTitleOverride(conversation.id, "  ")
        assertNull(repository.observe(conversation.id).first()?.titleOverride)
    }

    @Test
    fun `history is unbounded so creating many conversations drops none`() = runTest {
        repeat(63) { repository.create() }

        val all = repository.observeAll().first()
        // The first read seeds one initial thread, then every create adds one.
        assertEquals(64, all.size)
        assertEquals(repository.activeId(), all.first().id)
    }

    @Test
    fun `push is handed to the backend seam`() = runTest {
        val conversation = repository.create()
        val updated = repository.appendUser(conversation.id, "hello", null, "req-1")

        repository.push(updated)

        assertEquals(listOf(updated), pusher.pushed)
    }

    private class RecordingPusher : ConversationPusher {
        val pushed = mutableListOf<Conversation>()
        val deleted = mutableListOf<String>()

        override fun enqueue(conversation: Conversation) {
            pushed += conversation
        }

        override fun delete(conversationId: String) {
            deleted += conversationId
        }

        override suspend fun pullAll(): Boolean = false
    }
}
