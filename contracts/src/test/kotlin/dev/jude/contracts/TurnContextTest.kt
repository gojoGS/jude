package dev.jude.contracts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TurnContextTest {

    @Test
    fun `turn context round-trips with every field`() {
        val context = TurnContext(
            epochMillis = 1_796_000_000_000,
            timeZoneId = "Europe/Budapest",
            locale = "hu-HU",
            batteryPercent = 82,
            charging = true,
            screenOn = true,
            network = "wifi",
            latitude = 47.49791,
            longitude = 19.04024,
            nextEvent = NextEvent(
                title = "Dentist",
                startMillis = 1_796_003_600_000,
                endMillis = 1_796_006_300_000,
                allDay = false,
            ),
            screen = ScreenContext(
                appLabel = "Chrome",
                packageName = "com.android.chrome",
                text = "Groceries\nMilk\nEggs",
            ),
        )

        val encoded = JudeJson.encodeToString(TurnContext.serializer(), context)
        assertEquals(context, JudeJson.decodeFromString(TurnContext.serializer(), encoded))
    }

    @Test
    fun `screen context is optional and its absence is not encoded`() {
        val encoded = JudeJson.encodeToString(
            TurnContext.serializer(),
            TurnContext(epochMillis = 123),
        )

        assertEquals("""{"epochMillis":123}""", encoded)
        val decoded = JudeJson.decodeFromString(TurnContext.serializer(), encoded)
        assertNull(decoded.screen)
    }

    @Test
    fun `an older phone context without screen still decodes`() {
        val decoded = JudeJson.decodeFromString(
            TurnContext.serializer(),
            """{"epochMillis":123,"timeZoneId":"Europe/Budapest"}""",
        )

        assertEquals(123, decoded.epochMillis)
        assertNull(decoded.screen)
    }

    @Test
    fun `screen limits match the documented caps`() {
        assertEquals(4_000, ScreenLimits.MAX_TEXT_CHARS)
        assertEquals(80, ScreenLimits.MAX_LABEL_CHARS)
        assertEquals(200, ScreenLimits.MAX_PACKAGE_CHARS)
    }

    @Test
    fun `chat request without context still decodes`() {
        val request = JudeJson.decodeFromString(
            ChatRequest.serializer(),
            """{"conversationId":"c1","text":"hi","language":"en"}""",
        )

        assertEquals("hi", request.text)
        assertNull(request.context)
    }

    @Test
    fun `chat request carries the phone context`() {
        val request = JudeJson.decodeFromString(
            ChatRequest.serializer(),
            """{"conversationId":"c1","text":"hi","context":{"epochMillis":123,"timeZoneId":"Europe/Budapest"}}""",
        )

        assertEquals(123, request.context?.epochMillis)
        assertEquals("Europe/Budapest", request.context?.timeZoneId)
        assertNull(request.context?.batteryPercent)
    }

    @Test
    fun `absent context is omitted from the wire payload`() {
        val encoded = JudeJson.encodeToString(ChatRequest.serializer(), ChatRequest(text = "hi"))

        assertEquals("""{"text":"hi"}""", encoded)
    }
}
