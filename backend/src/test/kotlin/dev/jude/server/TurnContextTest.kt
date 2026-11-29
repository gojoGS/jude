package dev.jude.server

import dev.jude.contracts.ChatRequest
import dev.jude.contracts.JudeJson
import dev.jude.contracts.NextEvent
import dev.jude.contracts.ScreenContext
import dev.jude.contracts.ScreenLimits
import dev.jude.contracts.TurnContext
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnContextTest {

    private val instant = Instant.parse("2026-11-26T13:05:00Z").toEpochMilli()

    private fun context(
        epochMillis: Long = instant,
        timeZoneId: String? = "Europe/Budapest",
        locale: String? = null,
        batteryPercent: Int? = null,
        charging: Boolean? = null,
        screenOn: Boolean? = null,
        network: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        nextEvent: NextEvent? = null,
        screen: ScreenContext? = null,
    ) = TurnContext(
        epochMillis = epochMillis,
        timeZoneId = timeZoneId,
        locale = locale,
        batteryPercent = batteryPercent,
        charging = charging,
        screenOn = screenOn,
        network = network,
        latitude = latitude,
        longitude = longitude,
        nextEvent = nextEvent,
        screen = screen,
    )

    @Test
    fun `no context adds no block`() {
        assertNull(turnContextBlock(null))
    }

    @Test
    fun `renders the phone instant in the phone zone`() {
        val block = turnContextBlock(
            context(
                locale = "hu-HU",
                batteryPercent = 82,
                charging = true,
                screenOn = true,
                network = "wifi",
            ),
        )

        assertEquals(
            "Current context: Thursday 26 November 2026, 14:05, Europe/Budapest (hu-HU). " +
                "Phone 82% and charging, screen on, wifi.",
            block,
        )
    }

    @Test
    fun `renders the next event against the phone day`() {
        val block = turnContextBlock(
            context(
                nextEvent = NextEvent(
                    title = "Dentist",
                    startMillis = Instant.parse("2026-11-26T15:00:00Z").toEpochMilli(),
                    endMillis = Instant.parse("2026-11-26T15:45:00Z").toEpochMilli(),
                ),
            ),
        )

        assertTrue(block!!.endsWith("Next event: Dentist today 16:00-16:45."), block)
    }

    @Test
    fun `an all-day event has no clock time`() {
        val block = turnContextBlock(
            context(
                nextEvent = NextEvent(
                    title = "Anna's birthday",
                    startMillis = Instant.parse("2026-11-27T00:00:00Z").toEpochMilli(),
                    endMillis = Instant.parse("2026-11-28T00:00:00Z").toEpochMilli(),
                    allDay = true,
                ),
            ),
        )

        assertTrue(block!!.endsWith("Next event: Anna's birthday tomorrow, all day."), block)
    }

    @Test
    fun `absent optional fields add nothing`() {
        assertEquals(
            "Current context: Thursday 26 November 2026, 14:05, Europe/Budapest.",
            turnContextBlock(context()),
        )
    }

    @Test
    fun `coordinates are rounded to five decimals`() {
        val block = turnContextBlock(context(latitude = 47.49791234, longitude = 19.04024999))
        assertTrue(block!!.contains("Location: 47.49791, 19.04025."), block)
    }

    @Test
    fun `chat request decodes the phone screen object`() {
        val request = JudeJson.decodeFromString(
            ChatRequest.serializer(),
            """{"conversationId":"c1","text":"summarize","context":{"epochMillis":123,"screen":{"appLabel":"Chrome","packageName":"com.android.chrome","text":"Hello"}}}""",
        )

        assertEquals("Chrome", request.context?.screen?.appLabel)
        assertEquals("com.android.chrome", request.context?.screen?.packageName)
        assertEquals("Hello", request.context?.screen?.text)
    }

    @Test
    fun `screen text is its own section and appears exactly once`() {
        val screen = ScreenContext(
            appLabel = "Chrome",
            packageName = "com.android.chrome",
            text = "Total due: 4,200 Ft\nPay by Friday",
        )
        val context = context(screen = screen)
        val block = turnContextBlock(context)!!
        val prompt = composePrompt(
            languageDirective = "Reply in English.",
            instructionsBlock = null,
            memoryBlock = null,
            contextBlock = block,
            message = "What does this mean?",
        )

        assertEquals(1, Regex("Screen text from Chrome").findAll(prompt).count())
        assertTrue(prompt.contains("(the user asked Jude to read it):\nTotal due: 4,200 Ft"), prompt)
        assertTrue(prompt.endsWith("What does this mean?"), prompt)
        // The user's words stay last, and the screen text is not copied into the reply.
        assertFalse(prompt.substringAfterLast("What does this mean?").contains("Total due"))
    }

    @Test
    fun `empty screen text adds nothing to the block`() {
        val base = turnContextBlock(context())
        val blank = turnContextBlock(
            context(
                screen = ScreenContext(
                    appLabel = "   ",
                    packageName = "",
                    text = " \n ",
                ),
            ),
        )

        assertEquals(base, blank)
    }

    @Test
    fun `screen text is capped and labelled by package when the title is blank`() {
        val block = turnContextBlock(
            context(
                screen = ScreenContext(
                    appLabel = "",
                    packageName = "com.example.app",
                    text = "x".repeat(ScreenLimits.MAX_TEXT_CHARS + 500),
                ),
            ),
        )!!

        assertTrue(block.contains("Screen text from com.example.app"), block)
        val screenText = block.substringAfter("):\n")
        assertEquals(ScreenLimits.MAX_TEXT_CHARS, screenText.length)
        assertTrue(block.length <= MAX_TURN_CONTEXT_CHARS + ScreenLimits.MAX_TEXT_CHARS + 100)
    }

    @Test
    fun `output is deterministic and capped`() {
        val long = context(
            nextEvent = NextEvent(
                title = "x".repeat(2_000),
                startMillis = instant,
                endMillis = instant + 60 * 60_000,
            ),
        )

        val first = turnContextBlock(long)
        assertEquals(first, turnContextBlock(long))
        assertTrue(first!!.length <= MAX_TURN_CONTEXT_CHARS, "block was ${first.length} characters")
    }
}
