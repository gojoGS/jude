package dev.jude.assistant

import dev.jude.assistant.devices.DevicesJson
import dev.jude.assistant.devices.DevicesView
import dev.jude.assistant.devices.PairedDevice
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Relative last-seen wording, the current-phone marker, and the Settings summary numbers. */
class DevicesViewTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 11, 29, 12, 0, 0, 0, zone)
        .toInstant()
        .toEpochMilli()

    private fun iso(at: Long): String = Instant.ofEpochMilli(at).toString()

    private fun minutesAgo(minutes: Long): Long = now - minutes * 60_000L

    @Test
    fun `an absent last seen has no label`() {
        assertNull(DevicesView.lastSeenLabel(null as String?, now, zone, Locale.US))
        assertNull(DevicesView.lastSeenLabel(null as Long?, now, zone, Locale.US))
        assertNull(DevicesView.lastSeenLabel("not a timestamp", now, zone, Locale.US))
    }

    @Test
    fun `relative last seen covers seconds minutes hours and days`() {
        assertEquals("just now", DevicesView.lastSeenLabel(minutesAgo(0) + 30_000L, now, zone, Locale.US))
        assertEquals("5 min ago", DevicesView.lastSeenLabel(minutesAgo(5), now, zone, Locale.US))
        assertEquals("1 h ago", DevicesView.lastSeenLabel(minutesAgo(60), now, zone, Locale.US))
        assertEquals("2 h ago", DevicesView.lastSeenLabel(minutesAgo(125), now, zone, Locale.US))
        assertEquals("1 day ago", DevicesView.lastSeenLabel(minutesAgo(24 * 60), now, zone, Locale.US))
        assertEquals("3 days ago", DevicesView.lastSeenLabel(minutesAgo(3 * 24 * 60), now, zone, Locale.US))
    }

    @Test
    fun `an older last seen falls back to a short date`() {
        val monthAgo = ZonedDateTime.of(2026, 10, 30, 9, 0, 0, 0, zone)
            .toInstant()
            .toEpochMilli()
        assertEquals("Oct 30", DevicesView.lastSeenLabel(monthAgo, now, zone, Locale.US))
    }

    @Test
    fun `a future timestamp from clock skew reads as just now`() {
        assertEquals("just now", DevicesView.lastSeenLabel(now + 5_000L, now, zone, Locale.US))
    }

    @Test
    fun `created date is stable and locale driven`() {
        val at = ZonedDateTime.of(2026, 11, 29, 10, 15, 0, 0, zone)
            .toInstant()
            .toEpochMilli()
        assertEquals("Nov 29, 2026", DevicesView.createdLabel(iso(at), zone, Locale.US))
        assertNull(DevicesView.createdLabel("garbage", zone, Locale.US))
    }

    @Test
    fun `the current marker appears only for a stored real device id`() {
        assertTrue(DevicesView.isCurrent("phone-1", "phone-1"))
        assertFalse(DevicesView.isCurrent("phone-2", "phone-1"))
        assertFalse(DevicesView.isCurrent("phone-1", null))
        assertFalse(DevicesView.isCurrent("phone-1", ""))
        assertFalse(DevicesView.isCurrent("phone-1", DevicesView.LEGACY_ID))
    }

    @Test
    fun `rows carry the current marker and a null last seen for never seen`() {
        val devices = listOf(
            PairedDevice(
                id = "phone-1",
                name = "Pixel",
                createdAt = iso(minutesAgo(60 * 24 * 10)),
                lastSeenAt = iso(minutesAgo(7)),
            ),
            PairedDevice(
                id = "phone-2",
                name = "Old tablet",
                createdAt = iso(minutesAgo(60 * 24 * 30)),
                lastSeenAt = null,
                revokedAt = iso(minutesAgo(60 * 24 * 2)),
            ),
        )
        val rows = DevicesView.rows(devices, "phone-1", now, zone, Locale.US)

        assertEquals(2, rows.size)
        assertTrue(rows[0].current)
        assertEquals("7 min ago", rows[0].lastSeen)
        assertFalse(rows[1].current)
        assertNull(rows[1].lastSeen)
        assertTrue(rows[1].revoked)
        assertEquals("Nov 19, 2026", rows[0].created)
    }

    @Test
    fun `latest seen ignores revoked devices and missing timestamps`() {
        val devices = listOf(
            PairedDevice("a", "A", iso(minutesAgo(120)), lastSeenAt = iso(minutesAgo(120))),
            PairedDevice("b", "B", iso(minutesAgo(120)), lastSeenAt = null),
            PairedDevice(
                "c",
                "C",
                iso(minutesAgo(120)),
                lastSeenAt = iso(minutesAgo(5)),
                revokedAt = iso(minutesAgo(4)),
            ),
        )
        assertEquals(minutesAgo(120), DevicesView.latestSeen(devices))
    }

    @Test
    fun `the listing parser ignores any token field and keeps revoked rows`() {
        val raw = """
            {
              "devices": [
                {
                  "id": "phone-1",
                  "name": "Pixel",
                  "createdAt": "2026-11-29T10:15:00Z",
                  "lastSeenAt": "2026-11-29T11:55:00Z",
                  "revokedAt": null,
                  "token": "should-never-be-read"
                },
                {
                  "id": "phone-2",
                  "name": "Old tablet",
                  "createdAt": "2026-10-01T10:00:00Z",
                  "revokedAt": "2026-11-20T10:00:00Z"
                }
              ]
            }
        """.trimIndent()

        val devices = DevicesJson.parse(raw)
        assertEquals(2, devices.size)
        assertEquals("Pixel", devices[0].name)
        assertEquals("2026-11-29T11:55:00Z", devices[0].lastSeenAt)
        assertNull(devices[1].lastSeenAt)
        assertEquals("2026-11-20T10:00:00Z", devices[1].revokedAt)
    }
}
