package dev.jude.assistant

import dev.jude.assistant.actions.ToolPayloads
import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationHook
import dev.jude.assistant.automation.AutomationPolicy
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationText
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.contracts.AutomationHookArgs
import dev.jude.contracts.AutomationHookResult
import dev.jude.contracts.JudeJson
import java.time.ZoneId
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test


/**
 * The webhook trigger's phone-side rules: which ids accept a hook, how the payload reaches a
 * prompt, and that a firing still obeys the shared caps. Pure, so the engine's control flow is
 * covered without an Android context.
 */
class AutomationHookTest {

    private fun hook(id: Long = 1L, enabled: Boolean = true) = Automation(
        id = id,
        title = "Build",
        enabled = enabled,
        trigger = AutomationTrigger.Webhook,
        action = AutomationAction.Notify("Done"),
    )

    @Test
    fun `only an enabled webhook automation accepts a hook`() {
        assertNull(AutomationHook.reject(hook()))
        assertEquals(AutomationHook.DISABLED, AutomationHook.reject(hook(enabled = false)))
        assertEquals(AutomationHook.UNKNOWN, AutomationHook.reject(null))
        assertEquals(
            AutomationHook.UNKNOWN,
            AutomationHook.reject(hook().copy(trigger = AutomationTrigger.Manual)),
        )
        assertEquals(
            AutomationHook.UNKNOWN,
            AutomationHook.reject(
                hook().copy(trigger = AutomationTrigger.Time(AutomationRepeat.DAILY, hour = 7, minute = 0)),
            ),
        )
    }

    @Test
    fun `the hook payload becomes prompt turn context only when present`() {
        assertEquals(
            "Summarize the build",
            AutomationHook.promptWithText("Summarize the build", "   "),
        )
        assertEquals(
            "Summarize the build\n\nWebhook payload:\nBuild 7 failed",
            AutomationHook.promptWithText("Summarize the build", " Build 7 failed "),
        )
    }

    @Test
    fun `a webhook firing obeys the daily cap and cooldown`() {
        val now = 1_700_000_000_000L
        val automation = hook()

        assertEquals(
            AutomationPolicy.Block.DAILY_CAP,
            AutomationPolicy.block(automation, now, AutomationPolicy.DAILY_CAP),
        )
        assertEquals(
            AutomationPolicy.Block.COOLDOWN,
            AutomationPolicy.block(automation.copy(lastRunAt = now - 1_000L), now, 0),
        )
        assertNull(AutomationPolicy.block(automation, now, 0))
    }

    @Test
    fun `the trigger row says a webhook fires it`() {
        assertEquals(
            "When a webhook fires",
            AutomationText.trigger(AutomationTrigger.Webhook, 0L, ZoneId.of("UTC")),
        )
    }

    @Test
    fun `the app codec reads the hook args and writes the result`() {
        val args = ToolPayloads.args(
            AutomationHook.TOOL,
            JudeJson.parseToJsonElement("""{"id":42,"text":"Build 7 failed"}""").jsonObject,
        ) as AutomationHookArgs
        assertEquals(42L, args.id)
        assertEquals("Build 7 failed", args.text)

        val result = AutomationHookResult(
            accepted = true,
            code = AutomationHook.ACCEPTED,
            status = "Ran",
            message = "Done",
        )
        assertEquals(
            result,
            ToolPayloads.result(AutomationHook.TOOL, ToolPayloads.encodeResult(result)),
        )
    }
}
