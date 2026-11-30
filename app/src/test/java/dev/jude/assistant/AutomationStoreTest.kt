package dev.jude.assistant

import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationJson
import dev.jude.assistant.automation.AutomationPolicy
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.automation.AutomationValidation
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `jude_automations` file format. One fixture is a partial entry, like a row written by an
 * older build; it must load with defaults rather than losing the whole list.
 */
class AutomationStoreTest {

    private val sample = listOf(
        Automation(
            id = 1L,
            title = "Morning brief",
            enabled = true,
            trigger = AutomationTrigger.Time(
                AutomationRepeat.WEEKDAYS,
                hour = 7,
                minute = 0,
            ),
            action = AutomationAction.Prompt("Give me today's weather"),
            lastRunAt = 1_700_000_000_000L,
            lastStatus = AutomationPolicy.STATUS_RAN,
            consecutiveFailures = 0,
            createdAt = 1_690_000_000_000L,
        ),
        Automation(
            id = 2L,
            title = "Bank ping",
            enabled = false,
            trigger = AutomationTrigger.NotificationMatch("com.bank.app", "over 500"),
            action = AutomationAction.Notify("Bank alert", "Something large arrived"),
            lastStatus = AutomationPolicy.STATUS_SKIPPED_CAP,
            consecutiveFailures = 2,
            createdAt = 1_691_000_000_000L,
        ),
        Automation(
            id = 3L,
            title = "Charge",
            trigger = AutomationTrigger.Power(plugged = true, percentAtMost = 20),
            action = AutomationAction.Phone("control_torch", "{\"on\":true}"),
            createdAt = 1_692_000_000_000L,
        ),
        Automation(
            id = 4L,
            title = "Home",
            trigger = AutomationTrigger.Wifi("Home", connected = false),
            action = AutomationAction.Notify("Home", "Left the house"),
            createdAt = 1_693_000_000_000L,
        ),
        Automation(
            id = 5L,
            title = "Once",
            trigger = AutomationTrigger.Time(
                AutomationRepeat.ONCE,
                at = 1_800_000_000_000L,
                hour = 9,
                minute = 15,
            ),
            action = AutomationAction.Notify("One shot", ""),
            createdAt = 1_694_000_000_000L,
        ),
        Automation(
            id = 6L,
            title = "Manual",
            trigger = AutomationTrigger.Manual,
            action = AutomationAction.Prompt("Anything"),
            createdAt = 1_695_000_000_000L,
        ),
        Automation(
            id = 7L,
            title = "Dentist",
            trigger = AutomationTrigger.CalendarEvent(leadMinutes = 10, text = "Dentist"),
            action = AutomationAction.Notify("Leave soon", "Dentist in 10 minutes"),
            createdAt = 1_696_000_000_000L,
        ),
        Automation(
            id = 8L,
            title = "Build finished",
            trigger = AutomationTrigger.Webhook,
            action = AutomationAction.Prompt("Summarize the build log"),
            createdAt = 1_697_000_000_000L,
        ),
        Automation(
            id = 9L,
            title = "Gym",
            trigger = AutomationTrigger.Geofence(
                latitude = 52.52,
                longitude = 13.405,
                radiusMeters = 300,
                enter = false,
                label = "Gym",
            ),
            action = AutomationAction.Notify("Gym", "Left the gym"),
            createdAt = 1_698_000_000_000L,
        ),
    )

    @Test
    fun `every trigger and action kind round-trips`() {
        val decoded = AutomationJson.decode(AutomationJson.encode(sample))

        assertEquals(sample, decoded)
    }

    @Test
    fun `a partial old-format entry loads with defaults`() {
        val loaded = AutomationJson.decode("""[{"id": 9, "title": "Old row"}]""").single()

        assertEquals(9L, loaded.id)
        assertEquals("Old row", loaded.title)
        assertTrue(loaded.enabled)
        assertEquals(AutomationTrigger.Manual, loaded.trigger)
        assertEquals(AutomationAction.Notify("", ""), loaded.action)
        assertEquals(0L, loaded.lastRunAt)
        assertEquals("", loaded.lastStatus)
        assertEquals(0, loaded.consecutiveFailures)
        assertEquals(0L, loaded.createdAt)
    }

    @Test
    fun `an unknown trigger kind falls back to manual`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "X", "trigger": {"kind": "sms", "token": "abc"}, "action": {"kind": "notify", "title": "Hi"}}]""",
        ).single()

        assertEquals(AutomationTrigger.Manual, loaded.trigger)
        assertEquals(AutomationAction.Notify("Hi", ""), loaded.action)
    }

    @Test
    fun `a geofence trigger without optional fields loads with defaults`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "X", "trigger": {"kind": "geofence", "latitude": 52.52, "longitude": 13.405}, "action": {"kind": "notify", "title": "Hi"}}]""",
        ).single()

        assertEquals(
            AutomationTrigger.Geofence(
                latitude = 52.52,
                longitude = 13.405,
                radiusMeters = AutomationValidation.DEFAULT_RADIUS_METERS,
                enter = true,
                label = "",
            ),
            loaded.trigger,
        )
    }

    @Test
    fun `an empty geofence entry still loads`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "X", "trigger": {"kind": "geofence"}, "action": {"kind": "notify", "title": "Hi"}}]""",
        ).single()

        val trigger = loaded.trigger as AutomationTrigger.Geofence

        assertEquals(0.0, trigger.latitude, 0.0)
        assertEquals(AutomationValidation.DEFAULT_RADIUS_METERS, trigger.radiusMeters)
    }

    @Test
    fun `an out-of-range geofence radius and coordinate are clamped when loading`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "X", "trigger": {"kind": "geofence", "latitude": 120, "longitude": -13.405, "radiusMeters": 9999}, "action": {"kind": "notify", "title": "Hi"}}]""",
        ).single()

        assertEquals(
            AutomationTrigger.Geofence(
                latitude = AutomationValidation.MAX_LATITUDE,
                longitude = -13.405,
                radiusMeters = AutomationValidation.MAX_RADIUS_METERS,
            ),
            loaded.trigger,
        )
    }

    @Test
    fun `a calendar trigger without optional fields loads with the default lead`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "X", "trigger": {"kind": "calendar"}, "action": {"kind": "notify", "title": "Hi"}}]""",
        ).single()

        assertEquals(
            AutomationTrigger.CalendarEvent(AutomationValidation.DEFAULT_LEAD_MINUTES),
            loaded.trigger,
        )
    }

    @Test
    fun `an out-of-range calendar lead is clamped when loading`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "X", "trigger": {"kind": "calendar", "leadMinutes": 9999, "text": "Dentist"}}]""",
        ).single()

        assertEquals(
            AutomationTrigger.CalendarEvent(
                AutomationValidation.MAX_LEAD_MINUTES,
                "Dentist",
            ),
            loaded.trigger,
        )
    }

    @Test
    fun `a webhook trigger reads from its kind with every field defaulted`() {
        val loaded = AutomationJson.decode(
            """[{"id": 1, "title": "Hook", "trigger": {"kind": "webhook"}, "action": {"kind": "notify", "title": "Hi"}}]""",
        ).single()

        assertEquals(AutomationTrigger.Webhook, loaded.trigger)
        assertEquals(
            """{"kind":"webhook"}""",
            JSONArray(AutomationJson.encode(listOf(loaded))).getJSONObject(0).getJSONObject("trigger").toString(),
        )
    }

    @Test
    fun `the encoded row carries the fields the engine reads`() {
        val json = JSONArray(AutomationJson.encode(sample)).getJSONObject(0)

        assertTrue(json.has("id"))
        assertTrue(json.has("title"))
        assertTrue(json.has("enabled"))
        assertTrue(json.has("trigger"))
        assertTrue(json.has("action"))
        assertTrue(json.has("lastRunAt"))
        assertTrue(json.has("lastStatus"))
        assertTrue(json.has("consecutiveFailures"))
        assertTrue(json.has("createdAt"))
    }

    @Test
    fun `one unreadable row does not lose the rest`() {
        val loaded = AutomationJson.decode(
            """[
              {"id": 1, "title": "Good", "trigger": {"kind": "manual"}, "action": {"kind": "notify"}},
              {"id": 2, "title": 7, "trigger": {"kind": "manual"}}
            ]""",
        )

        assertEquals(1, loaded.size)
        assertEquals("Good", loaded.single().title)
    }

    @Test
    fun `a corrupt file is an empty store`() {
        assertEquals(emptyList<Automation>(), AutomationJson.decode("not json"))
    }
}
