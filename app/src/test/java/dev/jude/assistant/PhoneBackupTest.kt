package dev.jude.assistant

import dev.jude.assistant.backup.PhoneBackup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `phone.json` whitelist and the merge rules, exercised through the pure codec. */
class PhoneBackupTest {

    @Test
    fun `only whitelisted preferences are exported`() {
        val files = mapOf(
            "jude_backend" to mapOf(
                "token_cipher" to "secret-cipher",
                "token_iv" to "secret-iv",
                "url" to "https://laptop.example:8443",
            ),
            "jude_pairing" to mapOf("token_cipher" to "pairing-secret"),
            "jude_spotify_session" to mapOf("refresh_token" to "spotify-secret"),
            "jude_event_log" to mapOf("events" to "action history"),
            "jude_self_test" to mapOf("self_test" to "missed"),
            "jude_sms" to mapOf("messages" to "[{\"text\":\"bank code 1234\"}]"),
            "jude_automations" to mapOf(
                "automations" to """[{"id":1,"title":"Morning"}]""",
                "runs" to """{"1":{"day":"2026-01-01","count":3}}""",
                "last_ssid" to "HomeWifi",
            ),
            "jude_briefings" to mapOf(
                "briefings" to """[{"id":2,"name":"Brief"}]""",
                "enabled" to true,
                "runs" to """{"2":{"at":1}}""",
            ),
            "jude_reminders" to mapOf("reminders" to """[{"id":3,"label":"Call"}]"""),
            "jude_drafts" to mapOf("conv-1" to "half-written message"),
            "jude_voice" to mapOf(
                "spoken_replies" to true,
                "voice" to "alloy",
                "voice_hu" to "onyx",
                "speed" to 1.0f,
            ),
            "jude_appearance" to mapOf("theme" to "paper", "theme_mode" to "dark"),
            "jude_actions" to mapOf(
                "actions_enabled" to true,
                "blocked_packages" to setOf("com.bank.app"),
            ),
            "jude_notification_rules" to mapOf(
                "rules" to """[{"package":"com.discord","sender":"","mode":"mute","note":""}]""",
            ),
            "jude_screen" to mapOf(
                "enabled" to true,
                "ask_every_time" to true,
                "blocked_packages" to setOf("com.bank.app"),
            ),
        )

        val encoded = PhoneBackup.encode(files)
        val prefs = encoded.getJSONObject("prefs")

        assertTrue(prefs.has("jude_reminders"))
        assertTrue(prefs.has("jude_briefings"))
        assertTrue(prefs.has("jude_automations"))
        assertTrue(prefs.has("jude_drafts"))
        assertTrue(prefs.has("jude_voice"))
        assertTrue(prefs.has("jude_appearance"))
        assertEquals(
            setOf("theme", "theme_mode"),
            prefs.getJSONObject("jude_appearance").keys().asSequence().toSet(),
        )
        assertTrue(prefs.has("jude_actions"))
        assertTrue(prefs.has("jude_notification_rules"))
        assertTrue(prefs.has("jude_screen"))

        // Screen awareness travels as switches and package names; no captured text is present.
        val screen = prefs.getJSONObject("jude_screen")
        assertEquals(
            setOf("ask_every_time", "blocked_packages", "enabled"),
            screen.keys().asSequence().toSet(),
        )
        assertEquals(
            setOf("com.bank.app"),
            PhoneBackup.restoreValue("blocked_packages", screen.get("blocked_packages")) as Set<*>,
        )

        // Run counters, the last SSID, and briefing run lines are not preferences.
        val automations = prefs.getJSONObject("jude_automations")
        assertEquals(setOf("automations"), automations.keys().asSequence().toSet())
        val briefings = prefs.getJSONObject("jude_briefings")
        assertFalse(briefings.has("runs"))

        val text = encoded.toString()
        for (secret in listOf(
            "secret-cipher",
            "secret-iv",
            "pairing-secret",
            "spotify-secret",
            "bank code 1234",
            "action history",
            "HomeWifi",
            "jude_backend",
            "jude_pairing",
            "jude_spotify_session",
            "jude_event_log",
            "jude_self_test",
            "jude_sms",
        )) {
            assertFalse("$secret must not leave the phone", text.contains(secret))
        }
    }

    @Test
    fun `merge appends only missing array ids`() {
        val current = """[{"id":1,"label":"old call"},{"id":2,"label":"keep"}]"""
        val incoming = """[{"id":1,"label":"new call"},{"id":2,"label":"duplicate"},{"id":3,"label":"added"}]"""

        val merged = PhoneBackup.mergedValue("reminders", current, incoming) as String
        val array = JSONArray(merged)
        assertEquals(3, array.length())
        assertEquals("old call", array.getJSONObject(0).getString("label"))
        assertEquals("keep", array.getJSONObject(1).getString("label"))
        assertEquals("added", array.getJSONObject(2).getString("label"))

        assertNull(PhoneBackup.mergedValue("reminders", current, """[{"id":1,"label":"nothing new"}]"""))
        assertNull(PhoneBackup.mergeByIds(current, """[{"label":"no id"}]"""))
    }

    @Test
    fun `merge keeps existing scalars and unions the app lists`() {
        assertNull(PhoneBackup.mergedValue("theme", "paper", "submarine"))
        assertNull(PhoneBackup.mergedValue("quiet_start", 1320, 60))
        assertNull(PhoneBackup.mergedValue("voice", "alloy", "onyx"))

        val union = PhoneBackup.mergedValue(
            "disabled_tools",
            setOf("open_app"),
            JSONArray(listOf("open_app", "phone_call")),
        ) as Set<*>
        assertEquals(setOf("open_app", "phone_call"), union)
        assertNull(PhoneBackup.mergedValue("disabled_tools", setOf("open_app"), JSONArray(listOf("open_app"))))
    }

    @Test
    fun `merge keeps stored notification rules`() {
        val current = """[{"package":"com.discord","mode":"mute"}]"""
        val incoming = """[{"package":"com.bank","mode":"interrupt"}]"""
        // Rules have no id, so a merge never rewrites the phone's own list; replace restores it.
        assertNull(PhoneBackup.mergedValue("rules", current, incoming))
        assertEquals(
            incoming,
            PhoneBackup.restoreValue("rules", incoming) as String,
        )
    }

    @Test
    fun `restore converts each preference to the type its reader expects`() {
        assertEquals(1.5f, PhoneBackup.restoreValue("speed", 1.5) as Float)
        assertEquals(1320, PhoneBackup.restoreValue("quiet_start", 1320) as Int)
        assertEquals(true, PhoneBackup.restoreValue("spoken_replies", true) as Boolean)
        assertEquals("paper", PhoneBackup.restoreValue("theme", "paper") as String)
        assertEquals("dark", PhoneBackup.restoreValue("theme_mode", "dark") as String)
        assertEquals(
            setOf("com.bank.app"),
            PhoneBackup.restoreValue("blocked_packages", JSONArray(listOf("com.bank.app"))) as Set<*>,
        )
        assertEquals(
            "half-written message",
            PhoneBackup.restoreValue("conv-1", "half-written message") as String,
        )
        assertNull(PhoneBackup.restoreValue("theme", JSONObject.NULL))
    }

    @Test
    fun `a full encode and restore value round-trip keeps reminders and theme`() {
        val reminders = """[{"id":7,"kind":"alarm","triggerAt":1700000000000,"label":"Wake up"}]"""
        val encoded = PhoneBackup.encode(
            mapOf(
                "jude_reminders" to mapOf("reminders" to reminders),
                "jude_appearance" to mapOf("theme" to "penny_lane", "theme_mode" to "dark"),
                "jude_voice" to mapOf("speed" to 0.9f, "voice_hu" to "onyx"),
            ),
        )
        val prefs = encoded.getJSONObject("prefs")
        assertEquals(
            reminders,
            PhoneBackup.restoreValue(
                "reminders",
                prefs.getJSONObject("jude_reminders").get("reminders"),
            ),
        )
        assertEquals(
            "penny_lane",
            PhoneBackup.restoreValue(
                "theme",
                prefs.getJSONObject("jude_appearance").get("theme"),
            ),
        )
        assertEquals(
            "dark",
            PhoneBackup.restoreValue(
                "theme_mode",
                prefs.getJSONObject("jude_appearance").get("theme_mode"),
            ),
        )
        val speed = PhoneBackup.restoreValue("speed", prefs.getJSONObject("jude_voice").get("speed"))
        assertEquals(0.9f, speed as Float, 0.0001f)
        assertEquals(
            "onyx",
            PhoneBackup.restoreValue("voice_hu", prefs.getJSONObject("jude_voice").get("voice_hu")),
        )
    }
}
