package dev.jude.assistant.ui.conversations

import dev.jude.assistant.backend.KnowledgeSnapshot
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.NoteDto
import kotlinx.coroutines.Dispatchers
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

class KnowledgeViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a first load goes from loading to ready`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway()
        val viewModel = KnowledgeViewModel(gateway)

        viewModel.refresh()
        assertEquals(KnowledgeUiState.Loading, viewModel.state.value)

        advanceUntilIdle()

        val ready = viewModel.state.value as KnowledgeUiState.Ready
        assertEquals("Lisbon", ready.snapshot.memories.first().value)
        assertEquals(1, gateway.loadCalls)
    }

    @Test
    fun `a failed first load becomes the retry state`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway().apply {
            loadResult = Result.failure(IllegalStateException("laptop offline"))
        }
        val viewModel = KnowledgeViewModel(gateway)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(KnowledgeUiState.Failed(KnowledgeError.Unreachable), viewModel.state.value)
    }

    @Test
    fun `retry after a failure loads again`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway().apply {
            loadResult = Result.failure(IllegalStateException("laptop offline"))
        }
        val viewModel = KnowledgeViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()
        assertTrue(viewModel.state.value is KnowledgeUiState.Failed)

        gateway.loadResult = Result.success(knowledgeSnapshot())
        viewModel.retry()
        assertEquals(KnowledgeUiState.Loading, viewModel.state.value)
        advanceUntilIdle()

        assertTrue(viewModel.state.value is KnowledgeUiState.Ready)
        assertEquals(2, gateway.loadCalls)
    }

    @Test
    fun `an unpaired phone never calls the backend`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway().apply { configured = false }
        val viewModel = KnowledgeViewModel(gateway)

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(KnowledgeUiState.Failed(KnowledgeError.Unpaired), viewModel.state.value)
        assertEquals(0, gateway.loadCalls)
    }

    @Test
    fun `toggling a list item writes the new value and reloads`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway()
        val viewModel = KnowledgeViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()
        val list = knowledgeSnapshot().lists.first()
        val item = list.items.first()

        viewModel.toggleItem(list, item, true)
        advanceUntilIdle()

        assertEquals(Triple("Groceries", 1L, true), gateway.lastItemDone)
        assertEquals(2, gateway.loadCalls)
    }

    @Test
    fun `renaming a note saves the copy then drops the old title`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway()
        val viewModel = KnowledgeViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()
        val note = knowledgeSnapshot().notes.first()

        viewModel.editNote(note)
        viewModel.changeDialogText("Lisbon plan")
        viewModel.changeDialogBody("Ferry at nine")
        viewModel.confirmDialog()
        advanceUntilIdle()

        assertEquals("Lisbon plan" to "Ferry at nine", gateway.savedNotes.last())
        assertEquals("Old", gateway.deletedNote)
        val ready = viewModel.state.value as KnowledgeUiState.Ready
        assertNull(ready.dialog)
    }

    @Test
    fun `an empty dialog value keeps the editor open with a problem`() = runTest(dispatcher.scheduler) {
        val gateway = FakeKnowledgeGateway()
        val viewModel = KnowledgeViewModel(gateway)
        viewModel.refresh()
        advanceUntilIdle()

        viewModel.editMemory(knowledgeSnapshot().memories.first())
        viewModel.changeDialogText("   ")
        viewModel.confirmDialog()
        advanceUntilIdle()

        val ready = viewModel.state.value as KnowledgeUiState.Ready
        assertTrue(ready.dialog is KnowledgeDialog.EditMemory)
        assertEquals(DialogProblem.Required, ready.dialogProblem)
        assertEquals(1, gateway.loadCalls)
    }

    private class FakeKnowledgeGateway : KnowledgeGateway {
        var configured = true
        var loadResult: Result<KnowledgeSnapshot> = Result.success(knowledgeSnapshot())
        var loadCalls = 0
        var writeResult: Result<Unit> = Result.success(Unit)
        var lastItemDone: Triple<String, Long, Boolean>? = null
        var savedNotes = mutableListOf<Pair<String, String>>()
        var deletedNote: String? = null

        override fun isConfigured(): Boolean = configured

        override suspend fun load(): Result<KnowledgeSnapshot> {
            loadCalls++
            return loadResult
        }

        override suspend fun acceptSuggestion(id: Long, value: String?): Result<Unit> = writeResult

        override suspend fun dismissSuggestion(id: Long): Result<Unit> = writeResult

        override suspend fun updateMemory(key: String, value: String): Result<Unit> = writeResult

        override suspend fun deleteMemory(key: String): Result<Unit> = writeResult

        override suspend fun saveNote(title: String, body: String): Result<Unit> {
            savedNotes += title to body
            return writeResult
        }

        override suspend fun deleteNote(title: String): Result<Unit> {
            deletedNote = title
            return writeResult
        }

        override suspend fun addListItem(list: String, text: String): Result<Unit> = writeResult

        override suspend fun setItemDone(list: String, id: Long, done: Boolean): Result<Unit> {
            lastItemDone = Triple(list, id, done)
            return writeResult
        }

        override suspend fun deleteItem(list: String, id: Long): Result<Unit> = writeResult
    }
}

private fun knowledgeSnapshot(): KnowledgeSnapshot = KnowledgeSnapshot(
    memories = listOf(MemoryDto(key = "home", value = "Lisbon", updatedAt = "")),
    notes = listOf(NoteDto(title = "Old", body = "Old body", updatedAt = "")),
    lists = listOf(ListDto(name = "Groceries", items = listOf(ListItemDto(id = 1, text = "Milk")))),
    suggestions = listOf(
        MemorySuggestionDto(id = 7, key = "home", value = "Porto", createdAt = ""),
    ),
)
