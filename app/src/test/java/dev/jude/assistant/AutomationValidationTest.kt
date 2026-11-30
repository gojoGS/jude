package dev.jude.assistant

import dev.jude.assistant.actions.ToolPayloads
import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.automation.AutomationValidation
import dev.jude.contracts.AutomationChangeResult
import dev.jude.contracts.AutomationCreateArgs
import dev.jude.contracts.AutomationDeleteArgs
import dev.jude.contracts.AutomationItem
import dev.jude.contracts.AutomationListArgs
import dev.jude.contracts.AutomationListResult
import dev.jude.contracts.AutomationPauseArgs
import dev.jude.contracts.AutomationUpdateArgs
import dev.jude.contracts.JudeJson
import java.time.OffsetDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


/**
 * The rules the editor and the agent tools share, plus the wire payload mapping for the five
 * automation tools. A bad argument must fail here, before it can reach the engine.
 */
class AutomationValidationTest {

    private fun json(raw: String): JsonObject = JudeJson.parseToJsonElement(raw).jsonObject

    private val now = OffsetDateTime.parse("2026-11-29T10:00:00+01:00").toInstant().toEpochMilli()

    @Test
    fun `titles are trimmed and capped`() {
        assertEquals("Morning", AutomationValidation.title("  Morning  "))
        assertNull(AutomationValidation.title("   "))
        assertNull(AutomationValidation.title("x".repeat(AutomationValidation.MAX_TITLE + 1)))
    }

    @Test
    fun `a one-shot needs a future RFC3339 instant`() {
        val trigger = AutomationValidation.trigger(
            kind = "time",
            at = "2026-11-29T18:00:00+01:00",
            repeat = "once",
            now = now,
        ).getOrThrow()

        assertTrue(trigger is AutomationTrigger.Time)
        assertEquals(AutomationRepeat.ONCE, (trigger as AutomationTrigger.Time).repeat)
        assertEquals(
            OffsetDateTime.parse("2026-11-29T18:00:00+01:00").toInstant().toEpochMilli(),
            trigger.at,
        )

        assertTrue(
            AutomationValidation.trigger(
                kind = "time",
                at = "2026-11-29T09:00:00+01:00",
                repeat = "once",
                now = now,
            ).isFailure,
        )
        assertTrue(
            AutomationValidation.trigger(kind = "time", repeat = "once", now = now).isFailure,
        )
    }

    @Test
    fun `recurring time triggers validate their clock and days`() {
        val daily = AutomationValidation.trigger(
            kind = "time",
            repeat = "daily",
            hour = 7,
            minute = 30,
            now = now,
        ).getOrThrow()
        assertEquals(
            AutomationTrigger.Time(AutomationRepeat.DAILY, hour = 7, minute = 30),
            daily,
        )

        assertTrue(
            AutomationValidation.trigger(
                kind = "time",
                repeat = "daily",
                hour = 24,
                minute = 0,
                now = now,
            ).isFailure,
        )
        assertTrue(
            AutomationValidation.trigger(
                kind = "time",
                repeat = "weekly",
                hour = 7,
                minute = 0,
                days = emptyList(),
                now = now,
            ).isFailure,
        )
        assertEquals(
            AutomationTrigger.Time(
                AutomationRepeat.WEEKLY,
                hour = 7,
                minute = 0,
                days = listOf(2, 6),
            ),
            AutomationValidation.trigger(
                kind = "time",
                repeat = "weekly",
                hour = 7,
                minute = 0,
                days = listOf(6, 2, 9),
                now = now,
            ).getOrThrow(),
        )
        assertTrue(
            AutomationValidation.trigger(
                kind = "time",
                repeat = "monthly",
                hour = 7,
                minute = 0,
                now = now,
            ).isFailure,
        )
    }

    @Test
    fun `notification, power, wifi, and manual triggers validate`() {
        assertEquals(
            AutomationTrigger.NotificationMatch("com.bank.app", "over 500"),
            AutomationValidation.trigger(
                kind = "notification",
                packageName = " com.bank.app ",
                text = " over 500 ",
            ).getOrThrow(),
        )
        assertTrue(
            AutomationValidation.trigger(kind = "notification", packageName = " ").isFailure,
        )

        assertEquals(
            AutomationTrigger.Power(plugged = false, percentAtMost = 20),
            AutomationValidation.trigger(
                kind = "power",
                plugged = false,
                percentAtMost = 20,
            ).getOrThrow(),
        )
        assertTrue(
            AutomationValidation.trigger(kind = "power", plugged = true, percentAtMost = 101)
                .isFailure,
        )

        assertEquals(
            AutomationTrigger.Wifi("Home", connected = false),
            AutomationValidation.trigger(kind = "wifi", ssid = " Home ", connected = false)
                .getOrThrow(),
        )
        assertTrue(AutomationValidation.trigger(kind = "wifi", ssid = "").isFailure)

        assertEquals(
            AutomationTrigger.Manual,
            AutomationValidation.trigger(kind = "manual").getOrThrow(),
        )

        assertEquals(
            AutomationTrigger.CalendarEvent(leadMinutes = 10, text = "Dentist"),
            AutomationValidation.trigger(
                kind = "calendar",
                leadMinutes = 10,
                text = " Dentist ",
            ).getOrThrow(),
        )
        assertEquals(
            AutomationTrigger.CalendarEvent(leadMinutes = 5),
            AutomationValidation.trigger(kind = "calendar", leadMinutes = 5).getOrThrow(),
        )
        assertTrue(AutomationValidation.trigger(kind = "calendar").isFailure)
        assertTrue(
            AutomationValidation.trigger(kind = "calendar", leadMinutes = 0).isFailure,
        )
        assertTrue(
            AutomationValidation.trigger(kind = "calendar", leadMinutes = 1441).isFailure,
        )
        assertTrue(
            AutomationValidation.trigger(
                kind = "calendar",
                leadMinutes = 10,
                text = "x".repeat(AutomationValidation.MAX_TEXT_MATCH + 1),
            ).isFailure,
        )
    }

    @Test
    fun `actions validate and phone tools exclude automation and confirmation tools`() {
        assertEquals(
            AutomationAction.Notify("Hello", "Body"),
            AutomationValidation.action(kind = "notify", title = " Hello ", body = " Body ")
                .getOrThrow(),
        )
        assertTrue(AutomationValidation.action(kind = "notify", title = "").isFailure)

        assertEquals(
            AutomationAction.Prompt("What's the weather?"),
            AutomationValidation.action(kind = "prompt", prompt = " What's the weather? ")
                .getOrThrow(),
        )
        assertTrue(AutomationValidation.action(kind = "prompt", prompt = "").isFailure)

        assertEquals(
            AutomationAction.Phone("open_app", "{\"name\":\"Spotify\"}"),
            AutomationValidation.action(
                kind = "phone",
                phoneTool = "open_app",
                phoneArgs = "{\"name\":\"Spotify\"}",
            ).getOrThrow(),
        )
        assertEquals(
            AutomationAction.Phone("control_torch", ""),
            AutomationValidation.action(kind = "phone", phoneTool = "control_torch")
                .getOrThrow(),
        )
        assertTrue(
            AutomationValidation.action(kind = "phone", phoneTool = "request_confirmation").isFailure,
        )
        assertTrue(
            AutomationValidation.action(kind = "phone", phoneTool = "call_contact").isFailure,
        )
        assertTrue(
            AutomationValidation.action(kind = "phone", phoneTool = "automation_create").isFailure,
        )
        assertTrue(
            AutomationValidation.action(kind = "phone", phoneTool = "no_such_tool").isFailure,
        )
        assertTrue(
            AutomationValidation.action(
                kind = "phone",
                phoneTool = "open_app",
                phoneArgs = "[1,2]",
            ).isFailure,
        )
    }

    @Test
    fun `location triggers validate the circle and default the direction`() {
        assertEquals(
            AutomationTrigger.Geofence(
                latitude = 52.52,
                longitude = 13.405,
                radiusMeters = 200,
                enter = true,
                label = "Gym",
            ),
            AutomationValidation.trigger(
                kind = "geofence",
                latitude = 52.52,
                longitude = 13.405,
                label = " Gym ",
            ).getOrThrow(),
        )
        assertEquals(
            AutomationTrigger.Geofence(52.52, 13.405, 300, enter = false),
            AutomationValidation.trigger(
                kind = "geofence",
                latitude = 52.52,
                longitude = 13.405,
                radiusMeters = 300,
                enter = false,
            ).getOrThrow(),
        )

        for (radius in listOf(49, 5001)) {
            assertTrue(
                "radius $radius",
                AutomationValidation.trigger(
                    kind = "geofence",
                    latitude = 52.52,
                    longitude = 13.405,
                    radiusMeters = radius,
                ).isFailure,
            )
        }
        for ((lat, lon) in listOf(90.1 to 13.4, -90.1 to 13.4, 52.5 to 180.1, 52.5 to -180.1)) {
            assertTrue(
                "lat $lat lon $lon",
                AutomationValidation.trigger(
                    kind = "geofence",
                    latitude = lat,
                    longitude = lon,
                ).isFailure,
            )
        }
        assertTrue(AutomationValidation.trigger(kind = "geofence").isFailure)
        assertTrue(AutomationValidation.trigger(kind = "geofence", latitude = 52.5).isFailure)
        assertTrue(
            AutomationValidation.trigger(
                kind = "geofence",
                latitude = 52.5,
                longitude = 13.4,
                label = "x".repeat(AutomationValidation.MAX_GEOFENCE_LABEL + 1),
            ).isFailure,
        )
    }

    @Test
    fun `a full record revalidates before it is stored`() {
        val good = Automation(
            id = 1L,
            title = "Morning",
            trigger = AutomationTrigger.Time(AutomationRepeat.DAILY, hour = 7, minute = 0),
            action = AutomationAction.Notify("Hello"),
            createdAt = now,
        )
        assertTrue(AutomationValidation.validate(good, now).isSuccess)

        assertTrue(AutomationValidation.validate(good.copy(title = ""), now).isFailure)
        assertTrue(
            AutomationValidation.validate(good.copy(trigger = AutomationTrigger.Wifi("")), now)
                .isFailure,
        )
        assertTrue(
            AutomationValidation.validate(
                good.copy(trigger = AutomationTrigger.Time(AutomationRepeat.WEEKLY, hour = 7, minute = 0)),
                now,
            ).isFailure,
        )
        assertTrue(
            AutomationValidation.validate(good.copy(action = AutomationAction.Phone("nope")), now)
                .isFailure,
        )
        assertTrue(
            AutomationValidation.validate(good.copy(trigger = AutomationTrigger.CalendarEvent(0)), now)
                .isFailure,
        )
        assertTrue(
            AutomationValidation.validate(
                good.copy(trigger = AutomationTrigger.CalendarEvent(1441)),
                now,
            ).isFailure,
        )
        assertTrue(
            AutomationValidation.validate(
                good.copy(trigger = AutomationTrigger.CalendarEvent(10, "Dentist")),
                now,
            ).isSuccess,
        )
        assertTrue(
            AutomationValidation.validate(
                good.copy(trigger = AutomationTrigger.Geofence(52.52, 13.405, 200)),
                now,
            ).isSuccess,
        )
        assertTrue(
            AutomationValidation.validate(
                good.copy(trigger = AutomationTrigger.Geofence(52.52, 13.405, 49)),
                now,
            ).isFailure,
        )
        assertTrue(
            AutomationValidation.validate(
                good.copy(trigger = AutomationTrigger.Geofence(91.0, 13.405, 200)),
                now,
            ).isFailure,
        )
    }

    @Test
    fun `a webhook trigger needs nothing and a hook payload is capped`() {
        assertEquals(
            AutomationTrigger.Webhook,
            AutomationValidation.trigger(kind = "webhook").getOrThrow(),
        )
        assertEquals(
            AutomationTrigger.Webhook,
            AutomationValidation.trigger(kind = " WEBHOOK ").getOrThrow(),
        )

        val record = Automation(
            id = 3L,
            title = "Build",
            trigger = AutomationTrigger.Webhook,
            action = AutomationAction.Notify("Done"),
            createdAt = now,
        )
        assertTrue(AutomationValidation.validate(record, now).isSuccess)

        assertEquals("Build 7", AutomationValidation.hookText("  Build 7  ").getOrThrow())
        assertEquals("", AutomationValidation.hookText("   ").getOrThrow())
        assertTrue(
            AutomationValidation.hookText(
                "x".repeat(AutomationValidation.MAX_HOOK_TEXT + 1),
            ).isFailure,
        )
    }

    @Test
    fun `the wire payload decodes every automation argument`() {
        val create = ToolPayloads.args(
            "automation_create",
            json(
                """
                {
                  "title": "Morning",
                  "trigger": "time",
                  "repeat": "weekdays",
                  "hour": 7,
                  "minute": 0,
                  "action": "notify",
                  "notification_title": "Hi",
                  "enabled": true
                }
                """.trimIndent(),
            ),
        ) as AutomationCreateArgs

        assertEquals("Morning", create.title)
        assertEquals("time", create.trigger)
        assertEquals(7, create.hour)
        assertEquals(0, create.minute)
        assertEquals("Hi", create.notificationTitle)
        assertTrue(create.enabled)

        val phone = ToolPayloads.args(
            "automation_create",
            json(
                """{"title":"X","trigger":"manual","action":"phone","phone_tool":"open_app","phone_args":{"name":"Spotify"}}""",
            ),
        ) as AutomationCreateArgs
        assertEquals("open_app", phone.phoneTool)
        assertEquals("Spotify", phone.phoneArgs?.get("name")?.jsonPrimitive?.content)

        val calendar = ToolPayloads.args(
            "automation_create",
            json(
                """{"title":"Dentist","trigger":"calendar","leadMinutes":2,"text":"Dentist","action":"notify","notification_title":"Go"}""",
            ),
        ) as AutomationCreateArgs
        assertEquals(2, calendar.leadMinutes)
        assertEquals("Dentist", calendar.text)

        val geofence = ToolPayloads.args(
            "automation_create",
            json(
                """{"title":"Gym","trigger":"geofence","latitude":52.52,"longitude":13.405,"radiusMeters":300,"enter":false,"label":"Gym","action":"notify","notification_title":"Go"}""",
            ),
        ) as AutomationCreateArgs
        assertEquals(52.52, geofence.latitude)
        assertEquals(13.405, geofence.longitude)
        assertEquals(300, geofence.radiusMeters)
        assertFalse(geofence.enter!!)
        assertEquals("Gym", geofence.label)

        val update = ToolPayloads.args(
            "automation_update",
            json("""{"id": 4, "enabled": false}"""),
        ) as AutomationUpdateArgs
        assertEquals(4L, update.id)
        assertFalse(update.enabled!!)
        assertNull(update.title)
        assertNull(update.trigger)

        val calendarUpdate = ToolPayloads.args(
            "automation_update",
            json("""{"id": 4, "trigger": "calendar", "leadMinutes": 15}"""),
        ) as AutomationUpdateArgs
        assertEquals(15, calendarUpdate.leadMinutes)
        assertEquals("calendar", calendarUpdate.trigger)

        val geofenceUpdate = ToolPayloads.args(
            "automation_update",
            json(
                """{"id": 4, "trigger": "geofence", "latitude": 52.52, "longitude": 13.405, "radiusMeters": 300, "enter": false, "label": "Gym"}""",
            ),
        ) as AutomationUpdateArgs
        assertEquals("geofence", geofenceUpdate.trigger)
        assertEquals(52.52, geofenceUpdate.latitude)
        assertEquals(13.405, geofenceUpdate.longitude)
        assertEquals(300, geofenceUpdate.radiusMeters)
        assertFalse(geofenceUpdate.enter!!)
        assertEquals("Gym", geofenceUpdate.label)

        val pause = ToolPayloads.args(
            "automation_pause",
            json("""{"id": 4, "paused": true}"""),
        ) as AutomationPauseArgs
        assertEquals(4L, pause.id)
        assertTrue(pause.paused)

        val delete = ToolPayloads.args("automation_delete", json("""{"id": 4}"""))
            as AutomationDeleteArgs
        assertEquals(4L, delete.id)

        val list = ToolPayloads.args("automation_list", json("""{"limit": 5}"""))
            as AutomationListArgs
        assertEquals(5, list.limit)
    }

    @Test
    fun `automation result payloads round-trip through the app codec`() {
        val item = AutomationItem(
            id = 7L,
            title = "Home",
            enabled = true,
            trigger = "When Wi-Fi \"Home\" connects",
            action = "Notify \"Hi\"",
            lastRunAt = 123L,
            lastStatus = "Ran",
        )
        val listJson = ToolPayloads.encodeResult(AutomationListResult(listOf(item)))
        val decoded = ToolPayloads.result("automation_list", listJson) as AutomationListResult
        assertEquals(listOf(item), decoded.automations)

        val change = ToolPayloads.encodeResult(
            AutomationChangeResult(
                id = 7L,
                title = "Home",
                enabled = true,
                trigger = "Manual",
                action = "Notify \"Hi\"",
                lastRunAt = 0L,
                lastStatus = "Never run",
            ),
        )
        val changeDecoded = ToolPayloads.result("automation_update", change)
            as AutomationChangeResult
        assertEquals(7L, changeDecoded.id)
        assertEquals("Home", changeDecoded.title)
    }
}
