package dev.jude.assistant.ui.assistant

import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.ModelOption
import dev.jude.assistant.backend.ModelSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class AssistantViewModelTest {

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
    fun `loads the backend settings`() = runTest(dispatcher.scheduler) {
        val viewModel = AssistantViewModel(FakeAssistantGateway())

        advanceUntilIdle()

        val ready = viewModel.state.value as AssistantUiState.Ready
        assertEquals("gpt-5", ready.settings.effectiveModel?.id)
        assertEquals(12, ready.settings.steps)
    }

    @Test
    fun `a failed load becomes the failed state`() = runTest(dispatcher.scheduler) {
        val gateway = FakeAssistantGateway()
        gateway.loadResult = Result.failure(IllegalStateException("backend offline"))
        val viewModel = AssistantViewModel(gateway)

        advanceUntilIdle()

        val failed = viewModel.state.value as AssistantUiState.Failed
        assertEquals("backend offline", failed.message)
    }

    @Test
    fun `choosing a model sends the selection to the gateway`() = runTest(dispatcher.scheduler) {
        val gateway = FakeAssistantGateway()
        val viewModel = AssistantViewModel(gateway)
        advanceUntilIdle()

        viewModel.selectModel(ModelOption("openrouter", "claude-4", "Claude 4"))
        advanceUntilIdle()

        assertEquals("openrouter", gateway.lastModel?.providerID)
        assertEquals("claude-4", gateway.lastModel?.id)
    }

    @Test
    fun `instructions over the limit are rejected before the call`() = runTest(dispatcher.scheduler) {
        val gateway = FakeAssistantGateway()
        val viewModel = AssistantViewModel(gateway)
        advanceUntilIdle()

        viewModel.saveInstructions("x".repeat(ASSISTANT_MAX_INSTRUCTIONS + 1))
        advanceUntilIdle()

        val ready = viewModel.state.value as AssistantUiState.Ready
        assertEquals(
            AssistantFormError.InstructionsTooLong(ASSISTANT_MAX_INSTRUCTIONS),
            ready.instructionsError,
        )
        assertNull(gateway.lastInstructions)
    }

    @Test
    fun `an out of range step limit is flagged in the dialog`() = runTest(dispatcher.scheduler) {
        val gateway = FakeAssistantGateway()
        val viewModel = AssistantViewModel(gateway)
        advanceUntilIdle()

        viewModel.openStepsDialog()
        viewModel.updateStepsInput("0")
        viewModel.saveSteps()
        advanceUntilIdle()

        val ready = viewModel.state.value as AssistantUiState.Ready
        assertEquals(true, ready.stepsDialog?.invalid)
        assertNull(gateway.lastSteps)
    }

    @Test
    fun `resume reloads only after the first resume`() = runTest(dispatcher.scheduler) {
        val gateway = FakeAssistantGateway()
        val viewModel = AssistantViewModel(gateway)
        advanceUntilIdle()
        assertEquals(1, gateway.loadCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(1, gateway.loadCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(2, gateway.loadCalls)
    }

    private class FakeAssistantGateway : AssistantGateway {
        var loadResult: Result<AssistantSettings> = Result.success(settings())
        var loadCalls = 0
        var lastModel: ModelSelection? = null
        var lastInstructions: String? = null
        var lastSteps: Int? = null

        override suspend fun load(): Result<AssistantSettings> {
            loadCalls += 1
            return loadResult
        }

        override suspend fun setModel(model: ModelSelection?): Result<AssistantSettings> {
            lastModel = model
            return Result.success(settings(model = model))
        }

        override suspend fun setSteps(steps: Int): Result<AssistantSettings> {
            lastSteps = steps
            return Result.success(settings(steps = steps))
        }

        override suspend fun setInstructions(text: String): Result<AssistantSettings> {
            lastInstructions = text
            return Result.success(settings(instructions = text))
        }

        private fun settings(
            model: ModelSelection? = null,
            steps: Int? = 12,
            instructions: String = "",
        ): AssistantSettings = AssistantSettings(
            model = model,
            effectiveModel = model ?: ModelSelection("opencode-go", "gpt-5"),
            steps = steps,
            instructions = instructions,
            models = listOf(
                ModelOption("opencode-go", "gpt-5", "GPT Five"),
                ModelOption("openrouter", "claude-4", "Claude 4"),
            ),
        )
    }
}
