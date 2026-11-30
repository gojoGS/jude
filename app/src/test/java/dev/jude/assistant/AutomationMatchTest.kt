package dev.jude.assistant

import dev.jude.assistant.automation.AutomationMatch
import dev.jude.assistant.automation.AutomationNotificationEvent
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.automation.CalendarAutomationEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test


/** Trigger predicates: notification matching, battery thresholds, Wi-Fi connect/disconnect. */
class AutomationMatchTest {

    private fun notification(packageName: String = "com.bank.app", text: String = "") =
        AutomationTrigger.NotificationMatch(packageName = packageName, text = text)

    @Test
    fun `a package with no text filter matches any notification from that app`() {
        assertTrue(
            AutomationMatch.notification(
                notification(),
                AutomationNotificationEvent("com.bank.app", "Payment", "500 EUR"),
            ),
        )
    }

    @Test
    fun `the text filter is case-insensitive and checks title and body`() {
        val trigger = notification(text = "OVER 500")
        assertTrue(
            AutomationMatch.notification(
                trigger,
                AutomationNotificationEvent("com.bank.app", "Card", "You spent over 500 today"),
            ),
        )
        assertTrue(
            AutomationMatch.notification(
                trigger,
                AutomationNotificationEvent("com.bank.app", "Over 500", "Card used"),
            ),
        )
        assertFalse(
            AutomationMatch.notification(
                trigger,
                AutomationNotificationEvent("com.bank.app", "Card", "You spent 20"),
            ),
        )
    }

    @Test
    fun `another package never matches`() {
        assertFalse(
            AutomationMatch.notification(
                notification(),
                AutomationNotificationEvent("com.other.app", "Payment", "500"),
            ),
        )
    }

    @Test
    fun `Jude's own notifications never match, so an automation cannot trigger itself`() {
        assertFalse(
            AutomationMatch.notification(
                AutomationTrigger.NotificationMatch("dev.jude.assistant"),
                AutomationNotificationEvent(
                    "dev.jude.assistant",
                    "Morning brief",
                    "Anything",
                    fromJude = true,
                ),
            ),
        )
    }

    @Test
    fun `power matches the plug direction and the optional threshold`() {
        val charging = AutomationTrigger.Power(plugged = true)
        assertTrue(AutomationMatch.power(charging, plugged = true, percent = 40))
        assertFalse(AutomationMatch.power(charging, plugged = false, percent = 40))

        val low = AutomationTrigger.Power(plugged = true, percentAtMost = 20)
        assertTrue(AutomationMatch.power(low, plugged = true, percent = 20))
        assertFalse(AutomationMatch.power(low, plugged = true, percent = 21))
        assertFalse(AutomationMatch.power(low, plugged = true, percent = null))
    }

    @Test
    fun `wifi connect matches the current network and disconnect matches the one left`() {
        val connect = AutomationTrigger.Wifi(ssid = "Home", connected = true)
        assertTrue(AutomationMatch.wifi(connect, previousSsid = "Work", currentSsid = "Home"))
        assertFalse(AutomationMatch.wifi(connect, previousSsid = "Home", currentSsid = null))

        val disconnect = AutomationTrigger.Wifi(ssid = "Home", connected = false)
        assertTrue(AutomationMatch.wifi(disconnect, previousSsid = "Home", currentSsid = null))
        assertTrue(AutomationMatch.wifi(disconnect, previousSsid = "Home", currentSsid = "Work"))
        assertFalse(AutomationMatch.wifi(disconnect, previousSsid = "Work", currentSsid = "Home"))
    }

    private fun event(
        title: String = "Dentist",
        allDay: Boolean = false,
        canceled: Boolean = false,
    ) = CalendarAutomationEvent(
        begin = 1_800_000_000_000L,
        end = 1_800_003_600_000L,
        allDay = allDay,
        title = title,
        canceled = canceled,
    )

    @Test
    fun `a calendar text filter matches the title ignoring case`() {
        val trigger = AutomationTrigger.CalendarEvent(leadMinutes = 10, text = "DENT")
        assertTrue(AutomationMatch.calendar(trigger, event("Dentist")))
        assertFalse(AutomationMatch.calendar(trigger, event("Dinner")))
    }

    @Test
    fun `an empty calendar filter matches any timed event`() {
        val trigger = AutomationTrigger.CalendarEvent(leadMinutes = 10)
        assertTrue(AutomationMatch.calendar(trigger, event("Anything")))
        assertFalse(AutomationMatch.calendar(trigger, event("Anything", allDay = true)))
    }

    @Test
    fun `all-day and canceled events never match`() {
        val trigger = AutomationTrigger.CalendarEvent(leadMinutes = 10)
        assertFalse(AutomationMatch.calendar(trigger, event(allDay = true)))
        assertFalse(AutomationMatch.calendar(trigger, event(canceled = true)))
    }
}
