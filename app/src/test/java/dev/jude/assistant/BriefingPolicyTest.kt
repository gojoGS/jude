package dev.jude.assistant

import dev.jude.assistant.briefing.BriefingPolicy
import dev.jude.assistant.reminders.ReminderActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


class BriefingPolicyTest {

    @Test
    fun `a delivery inside ten minutes is skipped`() {
        val now = 1_800_000_000_000L

        assertTrue(BriefingPolicy.deliveredRecently(now, now - 9 * 60_000L))
        assertTrue(BriefingPolicy.deliveredRecently(now, now))
    }

    @Test
    fun `exactly ten minutes later is a fresh delivery`() {
        val now = 1_800_000_000_000L

        assertFalse(BriefingPolicy.deliveredRecently(now, now - 10 * 60_000L))
        assertFalse(BriefingPolicy.deliveredRecently(now, null))
    }

    @Test
    fun `a clock moved backwards still counts as recent`() {
        val now = 1_800_000_000_000L

        assertTrue(BriefingPolicy.deliveredRecently(now, now + 5 * 60_000L))
    }

    @Test
    fun `skip rules keep their precedence`() {
        val now = 1_800_000_000_000L
        val recent = now - 60_000L

        assertEquals(
            BriefingPolicy.SkipReason.FEATURE_OFF,
            BriefingPolicy.skipReason(false, false, running = true, now, recent),
        )
        assertEquals(
            BriefingPolicy.SkipReason.DISABLED,
            BriefingPolicy.skipReason(true, false, running = true, now, recent),
        )
        assertEquals(
            BriefingPolicy.SkipReason.ALREADY_RUNNING,
            BriefingPolicy.skipReason(true, true, running = true, now, recent),
        )
        assertEquals(
            BriefingPolicy.SkipReason.RECENT_DELIVERY,
            BriefingPolicy.skipReason(true, true, running = false, now, recent),
        )
        assertNull(BriefingPolicy.skipReason(true, true, running = false, now, null))
    }

    @Test
    fun `each briefing owns one named conversation`() {
        assertEquals("briefing-42", BriefingPolicy.conversationId(42L))
        assertNotEquals(
            BriefingPolicy.conversationId(42L),
            BriefingPolicy.conversationId(43L),
        )
        assertEquals("Briefing · Morning brief", BriefingPolicy.conversationTitle("  Morning   brief "))
        assertEquals("Briefing", BriefingPolicy.conversationTitle("   "))
        assertEquals(
            "Briefing · Give me my morning brief",
            BriefingPolicy.conversationTitle("", "Give me my morning brief"),
        )
    }

    @Test
    fun `a long briefing name is clipped in the conversation title`() {
        val title = BriefingPolicy.conversationTitle("a".repeat(120))

        assertTrue(title.startsWith("Briefing · a"))
        assertTrue(title.endsWith("…"))
        assertTrue(title.length < 120)
    }

    @Test
    fun `the notification preview collapses whitespace and clips`() {
        assertEquals("a b c", BriefingPolicy.preview(" a\n\n b   c "))
        assertEquals("", BriefingPolicy.preview("   "))
        assertEquals("abcde…", BriefingPolicy.preview("abcdefghij", limit = 5))
    }

    @Test
    fun `spoken text is capped so background playback stays short`() {
        val long = "x".repeat(5_000)

        assertEquals(
            BriefingPolicy.PREVIEW_CHARS + 1,
            BriefingPolicy.preview("x".repeat(1_000)).length,
        )
        assertTrue(BriefingPolicy.speechText(long).length < long.length)
    }

    @Test
    fun `day and time labels read like the settings screen`() {
        assertEquals("Mon–Fri", BriefingPolicy.daysLabel((1..5).toSet()))
        assertEquals("Every day", BriefingPolicy.daysLabel((1..7).toSet()))
        assertEquals("Mon, Wed, Sun", BriefingPolicy.daysLabel(setOf(7, 1, 3)))
        assertEquals("No days", BriefingPolicy.daysLabel(emptySet()))
        assertEquals("07:05", BriefingPolicy.timeLabel(7, 5))
        assertEquals("23:00", BriefingPolicy.timeLabel(23, 0))
    }

    @Test
    fun `speaking only happens when the briefing opts in`() {
        assertFalse(BriefingPolicy.speakAllowed(false, "hello", quietHours = false))
        assertFalse(BriefingPolicy.speakAllowed(true, "   ", quietHours = false))
        assertFalse(BriefingPolicy.speakAllowed(true, "hello", quietHours = true))
        assertTrue(BriefingPolicy.speakAllowed(true, "hello", quietHours = false))
    }

    @Test
    fun `one briefing never shares a request code with itself`() {
        val ids = (0 until 500).map { index -> 1_760_000_000_000L + index * 977L }

        for (id in ids) {
            val codes = setOf(
                BriefingPolicy.alarmRequestCode(id),
                BriefingPolicy.notificationId(id),
                BriefingPolicy.activityRequestCode(id),
                BriefingPolicy.actionRequestCode(id),
            )
            assertEquals("briefing codes collided for id $id", 4, codes.size)
        }

        val alarms = ids.map(BriefingPolicy::alarmRequestCode)
        assertEquals(ids.size, alarms.toSet().size)
    }

    @Test
    fun `briefing codes never collide with reminder codes`() {
        val ids = (0 until 500).map { index -> 1_760_000_000_000L + index * 977L }

        for (id in ids) {
            val briefing = setOf(
                BriefingPolicy.alarmRequestCode(id),
                BriefingPolicy.notificationId(id),
                BriefingPolicy.activityRequestCode(id),
                BriefingPolicy.actionRequestCode(id),
            )
            val reminders = setOf(
                ReminderActions.Action.DONE.requestCode(id),
                ReminderActions.Action.SNOOZE.requestCode(id),
                ReminderActions.activityRequestCode(id),
                // ReminderScheduler/ReminderReceiver use the raw folded id for their broadcast
                // and notification ids; mirrored here because those companions are Android types.
                (id xor (id ushr 32)).toInt(),
            )
            assertTrue(
                "briefing code collided with a reminder code for id $id",
                briefing.intersect(reminders).isEmpty(),
            )
        }
    }
}
