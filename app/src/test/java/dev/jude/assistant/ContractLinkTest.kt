package dev.jude.assistant

import dev.jude.contracts.AutomationHook as SharedHook
import dev.jude.contracts.AutomationLimits
import dev.jude.contracts.CalendarWriteLimits
import dev.jude.contracts.ConfirmLimits
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ReplyLimits
import dev.jude.contracts.ScreenLimits
import dev.jude.contracts.SnapshotLimits
import dev.jude.contracts.ToolWire
import dev.jude.contracts.WireEvents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone and the backend share string contracts that no compiler checks: a tool id or an SSE
 * `type` that drifts here fails only at runtime, in front of the user.
 */
class ContractLinkTest {

    @Test
    fun `phone handles exactly the advertised tools`() {
        assertEquals(
            PhoneTools.all.map { it.name }.toSet(),
            PhoneAction.entries.map { it.id }.toSet(),
        )
    }

    @Test
    fun `every action has user copy`() {
        for (action in PhoneAction.entries) {
            assertTrue(action.id, action.settingsLabel.isNotBlank())
            assertTrue(action.id, action.chipLabel.isNotBlank())
            assertTrue(action.id, action.description.isNotBlank())
        }
    }

    @Test
    fun `sse event names match the contract`() {
        assertEquals(WireEvents.ALL, SseEvent.ALL)
    }

    @Test
    fun `tool phases match the contract`() {
        assertEquals(WireEvents.RUNNING, SseEvent.RUNNING)
        assertEquals(WireEvents.FINISHED, SseEvent.FINISHED)
    }

    @Test
    fun `every action has a typed args payload on both sides`() {
        for (action in PhoneAction.entries) {
            assertNotNull(action.id, ToolWire.argsSerializer(action.id))
            assertNotNull(action.id, ToolPayloads.args(action.id, JSONObject()))
        }
    }

    @Test
    fun `every data-producing action has a typed result payload`() {
        // Cancelling a reminder is the one tool that answers with a message only.
        val noData = setOf("cancel_reminder")
        for (action in PhoneAction.entries.filter { it.id !in noData }) {
            assertNotNull(action.id, ToolWire.resultSerializer(action.id))
        }
    }

    @Test
    fun `transcript limits mirror the shared snapshot constants`() {
        assertEquals(SnapshotLimits.MAX_MESSAGES, ConversationCodec.MAX_MESSAGES)
        assertEquals(SnapshotLimits.PHONE_TITLE_CHARS, ConversationCodec.MAX_TITLE_CHARS)
    }

    @Test
    fun `action limits mirror the shared confirmation constants`() {
        assertEquals(ConfirmLimits.TITLE_MIN, ActionLimits.TITLE_MIN)
        assertEquals(ConfirmLimits.TITLE_MAX, ActionLimits.TITLE_MAX)
        assertEquals(ConfirmLimits.KIND_MAX, ActionLimits.KIND_MAX)
        assertEquals(ConfirmLimits.MESSAGE_MAX, ActionLimits.MESSAGE_MAX)
        assertEquals(ConfirmLimits.NOTE_MAX, ActionLimits.NOTE_MAX)
        assertEquals(ConfirmLimits.ALLOW_LABEL_MAX, ActionLimits.ALLOW_LABEL_MAX)
        assertEquals(ConfirmLimits.FIELDS_MAX, ActionLimits.FIELDS_MAX)
        assertEquals(ConfirmLimits.FIELD_LABEL_MIN, ActionLimits.FIELD_LABEL_MIN)
        assertEquals(ConfirmLimits.FIELD_LABEL_MAX, ActionLimits.FIELD_LABEL_MAX)
        assertEquals(ConfirmLimits.FIELD_VALUE_MIN, ActionLimits.FIELD_VALUE_MIN)
        assertEquals(ConfirmLimits.FIELD_VALUE_MAX, ActionLimits.FIELD_VALUE_MAX)
    }

    @Test
    fun `automation caps mirror the shared constants`() {
        assertEquals(AutomationLimits.DAILY_CAP, AutomationPolicy.DAILY_CAP)
        assertEquals(AutomationLimits.COOLDOWN_MS, AutomationPolicy.COOLDOWN_MS)
        assertEquals(
            AutomationLimits.MAX_CONSECUTIVE_FAILURES,
            AutomationPolicy.MAX_CONSECUTIVE_FAILURES,
        )
        assertEquals(AutomationLimits.TITLE_MAX, AutomationValidation.MAX_TITLE)
        assertEquals(AutomationLimits.NOTIFY_BODY_MAX, AutomationValidation.MAX_NOTIFY_BODY)
        assertEquals(AutomationLimits.PROMPT_MAX, AutomationValidation.MAX_PROMPT)
        assertEquals(AutomationLimits.TEXT_MATCH_MAX, AutomationValidation.MAX_TEXT_MATCH)
        assertEquals(AutomationLimits.PACKAGE_MAX, AutomationValidation.MAX_PACKAGE)
        assertEquals(AutomationLimits.SSID_MAX, AutomationValidation.MAX_SSID)
        assertEquals(AutomationLimits.PHONE_ARGS_MAX, AutomationValidation.MAX_PHONE_ARGS)
        assertEquals(AutomationLimits.LIST_LIMIT_MAX, AutomationValidation.MAX_LIST)
        assertEquals(AutomationLimits.HOOK_TEXT_MAX, AutomationValidation.MAX_HOOK_TEXT)
        assertEquals(AutomationLimits.CALENDAR_LEAD_MIN, AutomationValidation.MIN_LEAD_MINUTES)
        assertEquals(AutomationLimits.CALENDAR_LEAD_MAX, AutomationValidation.MAX_LEAD_MINUTES)
        assertEquals(
            AutomationLimits.CALENDAR_LEAD_DEFAULT,
            AutomationValidation.DEFAULT_LEAD_MINUTES,
        )
        assertEquals(AutomationLimits.GEOFENCE_RADIUS_MIN, AutomationValidation.MIN_RADIUS_METERS)
        assertEquals(AutomationLimits.GEOFENCE_RADIUS_MAX, AutomationValidation.MAX_RADIUS_METERS)
        assertEquals(
            AutomationLimits.GEOFENCE_RADIUS_DEFAULT,
            AutomationValidation.DEFAULT_RADIUS_METERS,
        )
        assertEquals(AutomationLimits.GEOFENCE_LABEL_MAX, AutomationValidation.MAX_GEOFENCE_LABEL)
        assertEquals(
            AutomationLimits.GEOFENCE_LATITUDE_MIN,
            AutomationValidation.MIN_LATITUDE,
            0.0,
        )
        assertEquals(
            AutomationLimits.GEOFENCE_LATITUDE_MAX,
            AutomationValidation.MAX_LATITUDE,
            0.0,
        )
        assertEquals(
            AutomationLimits.GEOFENCE_LONGITUDE_MIN,
            AutomationValidation.MIN_LONGITUDE,
            0.0,
        )
        assertEquals(
            AutomationLimits.GEOFENCE_LONGITUDE_MAX,
            AutomationValidation.MAX_LONGITUDE,
            0.0,
        )
    }

    @Test
    fun `screen awareness limits mirror the shared constants`() {
        assertEquals(ScreenLimits.MAX_TEXT_CHARS, ScreenTextRules.MAX_CHARS)
        assertEquals(ScreenLimits.MAX_TEXT_CHARS, TurnContextBuilder.MAX_SCREEN_CHARS)
        assertEquals(ScreenLimits.MAX_LABEL_CHARS, ScreenTextRules.MAX_LABEL_CHARS)
        assertEquals(ScreenLimits.MAX_LABEL_CHARS, TurnContextBuilder.MAX_SCREEN_LABEL_CHARS)
        assertEquals(ScreenLimits.MAX_PACKAGE_CHARS, ScreenTextRules.MAX_PACKAGE_CHARS)
        assertEquals(ScreenLimits.MAX_PACKAGE_CHARS, TurnContextBuilder.MAX_SCREEN_PACKAGE_CHARS)
    }

    @Test
    fun `notification reply limits mirror the shared constants`() {
        assertEquals(ReplyLimits.MAX_KEY, NotificationReply.MAX_KEY)
        assertEquals(ReplyLimits.MAX_TEXT, NotificationReply.MAX_TEXT)
    }

    @Test
    fun `calendar write caps mirror the shared constants`() {
        assertEquals(CalendarWriteLimits.TITLE_MAX, CalendarWrites.MAX_TITLE)
        assertEquals(CalendarWriteLimits.LOCATION_MAX, CalendarWrites.MAX_LOCATION)
        assertEquals(CalendarWriteLimits.DESCRIPTION_MAX, CalendarWrites.MAX_DESCRIPTION)
        assertEquals(CalendarWriteLimits.ATTENDEES_MAX, CalendarWrites.MAX_ATTENDEES)
        assertEquals(CalendarWriteLimits.CALENDAR_NAME_MAX, CalendarWrites.MAX_CALENDAR_NAME)
        assertEquals(CalendarWriteLimits.DURATION_MAX_MINUTES, CalendarWrites.MAX_DURATION_MINUTES)
        assertEquals(CalendarWriteLimits.DURATION_DEFAULT_MINUTES, CalendarWrites.DEFAULT_DURATION_MINUTES)
        assertEquals(CalendarWriteLimits.UNDO_WINDOW_MS, CalendarWrites.UNDO_WINDOW_MS)
        assertEquals(CalendarWriteLimits.UNDO_MAX_RECORDS, CalendarWrites.MAX_UNDO_RECORDS)
    }

    @Test
    fun `the webhook hook wire mirrors the shared contract`() {
        assertEquals(SharedHook.TOOL, AutomationHook.TOOL)
        assertEquals(SharedHook.ACCEPTED, AutomationHook.ACCEPTED)
        assertEquals(SharedHook.UNKNOWN, AutomationHook.UNKNOWN)
        assertEquals(SharedHook.DISABLED, AutomationHook.DISABLED)
        assertEquals(SharedHook.TEXT_TOO_LONG, AutomationHook.TEXT_TOO_LONG)
    }
}
