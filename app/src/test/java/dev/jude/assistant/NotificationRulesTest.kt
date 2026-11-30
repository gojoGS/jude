package dev.jude.assistant

import dev.jude.assistant.automation.NotificationRule
import dev.jude.assistant.automation.NotificationRuleMatch
import dev.jude.assistant.automation.NotificationRuleMode
import dev.jude.assistant.automation.NotificationRulesJson
import dev.jude.assistant.briefing.BriefingNotificationItem
import dev.jude.assistant.briefing.BriefingNotifications
import dev.jude.assistant.briefing.BriefingSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rule precedence, the effects every consumer reads, the file format, and the cap. The store's
 * codec and matcher are the same functions the Android wrapper calls, so this covers the phone
 * without booting Android.
 */
class NotificationRulesTest {

    private val discord = NotificationRule("com.discord", mode = NotificationRuleMode.MUTE)
    private val anna = NotificationRule(
        packageName = "com.discord",
        sender = "Anna",
        mode = NotificationRuleMode.ALLOW,
    )

    @Test
    fun `a sender rule beats a package-only rule`() {
        val rules = listOf(discord, anna)

        assertEquals(NotificationRuleMode.ALLOW, NotificationRuleMatch.mode(rules, "com.discord", "Anna"))
        assertEquals(NotificationRuleMode.MUTE, NotificationRuleMatch.mode(rules, "com.discord", "Bob"))
        assertEquals(NotificationRuleMode.MUTE, NotificationRuleMatch.mode(rules, "com.discord", null))
    }

    @Test
    fun `the longest sender match wins`() {
        val rules = listOf(
            NotificationRule("com.discord", "Ann", NotificationRuleMode.MUTE),
            NotificationRule("com.discord", "Anna Smith", NotificationRuleMode.ALLOW),
        )

        assertEquals(
            NotificationRuleMode.ALLOW,
            NotificationRuleMatch.mode(rules, "com.discord", "Anna Smith"),
        )
        assertEquals(
            NotificationRuleMode.MUTE,
            NotificationRuleMatch.mode(rules, "com.discord", "Ann Lee"),
        )
    }

    @Test
    fun `an equally specific sender match keeps insertion order`() {
        val rules = listOf(
            NotificationRule("com.discord", "Anna", NotificationRuleMode.MUTE),
            NotificationRule("com.discord", "Anna", NotificationRuleMode.INTERRUPT),
        )

        assertEquals(
            NotificationRuleMode.MUTE,
            NotificationRuleMatch.mode(rules, "com.discord", "Anna"),
        )
    }

    @Test
    fun `package matching ignores case and blank packages never match`() {
        val rule = NotificationRule("com.Discord", mode = NotificationRuleMode.INTERRUPT)

        assertEquals(
            NotificationRuleMode.INTERRUPT,
            NotificationRuleMatch.mode(listOf(rule), "com.discord", "anything"),
        )
        assertNull(NotificationRuleMatch.resolve(listOf(rule), "", "anything"))
    }

    @Test
    fun `muted apps and senders are dropped from a briefing summary`() {
        val items = listOf(
            BriefingNotificationItem("com.discord", "Anna", "Discord", "Anna", "Are you up?"),
            BriefingNotificationItem("com.bank", "Bank", "Bank", "Payment", "500 arrived"),
        )

        val visible = BriefingNotifications.visible(
            items,
            listOf(NotificationRule("com.discord", mode = NotificationRuleMode.MUTE)),
        )

        assertEquals(listOf("com.bank"), visible.map { it.packageName })
        val prompt = BriefingNotifications.prompt("Morning brief.", visible)
        assertTrue(prompt.contains("Morning brief."))
        assertTrue(prompt.contains("Bank: Payment — 500 arrived"))
        assertFalse(prompt.contains("Discord"))
    }

    @Test
    fun `a muted sender only hides that sender's notification`() {
        val items = listOf(
            BriefingNotificationItem("com.discord", "Anna", "Discord", "Anna", "Hi"),
            BriefingNotificationItem("com.discord", "Bob", "Discord", "Bob", "Yo"),
        )
        val visible = BriefingNotifications.visible(
            items,
            listOf(NotificationRule("com.discord", "Anna", NotificationRuleMode.MUTE)),
        )

        assertEquals(listOf("Bob"), visible.map { it.sender })
    }

    @Test
    fun `an all-muted summary leaves the prompt untouched`() {
        val items = listOf(
            BriefingNotificationItem("com.discord", "Anna", "Discord", "Anna", "Hi"),
        )
        val rules = listOf(NotificationRule("com.discord", mode = NotificationRuleMode.MUTE))
        val visible = BriefingNotifications.visible(items, rules)

        assertTrue(visible.isEmpty())
        assertEquals("Morning brief.", BriefingNotifications.prompt("Morning brief.", visible))
    }

    @Test
    fun `quiet hours cross midnight and a delivery is blocked without an interrupt`() {
        val start = 22 * 60
        val end = 7 * 60

        assertTrue(BriefingSchedule.inQuietHours(23 * 60 + 30, start, end))
        assertTrue(BriefingSchedule.inQuietHours(0, start, end))
        assertFalse(BriefingSchedule.inQuietHours(12 * 60, start, end))
        assertTrue(NotificationRuleMatch.quietDeliveryBlocked(true, false, false))
        assertFalse(NotificationRuleMatch.quietDeliveryBlocked(true, false, true))
        assertFalse(NotificationRuleMatch.quietDeliveryBlocked(true, true, false))
        assertFalse(NotificationRuleMatch.quietDeliveryBlocked(false, false, false))
    }

    @Test
    fun `an interrupt rule matches the posting app or sender`() {
        val rules = listOf(
            NotificationRule("com.bank", mode = NotificationRuleMode.INTERRUPT),
            NotificationRule("com.discord", "Anna", NotificationRuleMode.INTERRUPT),
        )

        assertTrue(
            NotificationRuleMatch.interruptsAny(rules, listOf("com.discord" to "Bob", "com.bank" to "Bank")),
        )
        assertTrue(NotificationRuleMatch.interrupts(rules, "com.discord", "Anna Smith"))
        assertFalse(NotificationRuleMatch.interrupts(rules, "com.discord", "Bob"))
    }

    @Test
    fun `the rules file round-trips and drops an unreadable entry`() {
        val rules = listOf(
            NotificationRule("com.discord", "", NotificationRuleMode.MUTE, "No pings"),
            NotificationRule("com.bank", "Bank", NotificationRuleMode.INTERRUPT, "Large payments"),
        )

        val decoded = NotificationRulesJson.decode(NotificationRulesJson.encode(rules))

        assertEquals(rules, decoded)
        assertEquals(
            emptyList<NotificationRule>(),
            NotificationRulesJson.decode("""[{"sender":"Anna"},{"package":""}]"""),
        )
        assertEquals(NotificationRuleMode.ALLOW, NotificationRulesJson.decode(
            """[{"package":"com.example.app","mode":"from-the-future"}]""",
        ).single().mode)
        assertEquals(emptyList<NotificationRule>(), NotificationRulesJson.decode("not json"))
    }

    @Test
    fun `the list is capped at fifty rules in insertion order`() {
        var rules = emptyList<NotificationRule>()
        repeat(NotificationRuleMatch.MAX_RULES) { index ->
            rules = NotificationRuleMatch.appended(rules, NotificationRule("com.app.$index"))
                ?: error("rule $index was refused below the cap")
        }

        assertEquals(50, rules.size)
        assertEquals("com.app.0", rules.first().packageName)
        assertEquals("com.app.49", rules.last().packageName)
        assertNull(NotificationRuleMatch.appended(rules, NotificationRule("com.one.too.many")))
    }

    @Test
    fun `an empty package is never stored`() {
        assertNull(NotificationRuleMatch.appended(emptyList(), NotificationRule("  ")))
    }
}
