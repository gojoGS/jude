package dev.jude.contracts

import kotlin.test.Test
import kotlin.test.assertEquals

class TurnEventTest {

    @Test
    fun `usage event serializes with its own type`() {
        val encoded = JudeJson.encodeToString(
            TurnEvent.serializer(),
            TurnEvent.Usage(
                costUsd = 0.0031,
                inputTokens = 12_000,
                outputTokens = 340,
                cachedInputTokens = 1_000,
            ),
        )

        assertEquals(
            """{"type":"usage","costUsd":0.0031,"inputTokens":12000,"outputTokens":340,"cachedInputTokens":1000}""",
            encoded,
        )
    }

    @Test
    fun `zero usage omits default fields and still decodes`() {
        val encoded = JudeJson.encodeToString(
            TurnEvent.serializer(),
            TurnEvent.Usage(costUsd = 0.0, inputTokens = 0, outputTokens = 0),
        )

        assertEquals("""{"type":"usage"}""", encoded)
        assertEquals(
            TurnEvent.Usage(),
            JudeJson.decodeFromString(TurnEvent.serializer(), encoded),
        )
    }

    @Test
    fun `memory suggestion event carries its queued id and round-trips`() {
        val event = TurnEvent.MemorySuggestion(
            id = 7,
            key = "sister's birthday",
            value = "May 3",
        )
        val encoded = JudeJson.encodeToString(TurnEvent.serializer(), event)

        assertEquals(
            """{"type":"memory_suggestion","id":7,"key":"sister's birthday","value":"May 3"}""",
            encoded,
        )
        assertEquals(event, JudeJson.decodeFromString(TurnEvent.serializer(), encoded))
        assertEquals(true, WireEvents.MEMORY_SUGGESTION in WireEvents.ALL)
    }

    @Test
    fun `notice event carries its error state`() {
        val event = TurnEvent.Notice("Could not file the bug report", ok = false)
        val encoded = JudeJson.encodeToString(TurnEvent.serializer(), event)

        assertEquals(
            """{"type":"notice","text":"Could not file the bug report","ok":false}""",
            encoded,
        )
        assertEquals(event, JudeJson.decodeFromString(TurnEvent.serializer(), encoded))
        assertEquals(TurnEvent.Notice("Session reset"), JudeJson.decodeFromString(
            TurnEvent.serializer(),
            """{"type":"notice","text":"Session reset"}""",
        ))
    }

    @Test
    fun `message usage round-trips inside the snapshot`() {
        val usage = UsageStats(costUsd = 0.0012, inputTokens = 90, outputTokens = 12, cachedInputTokens = 800)
        val message = ChatMessage(fromUser = false, text = "hi", usage = usage)

        val encoded = JudeJson.encodeToString(ChatMessage.serializer(), message)
        val decoded = JudeJson.decodeFromString(ChatMessage.serializer(), encoded)

        assertEquals(message, decoded)
        assertEquals(usage, decoded.usage)
    }

    @Test
    fun `conversation totals survive a round-trip`() {
        val conversation = Conversation(
            id = "c1",
            costUsd = 0.0043,
            inputTokens = 2_379,
            outputTokens = 43,
            cachedInputTokens = 800,
        )

        val encoded = JudeJson.encodeToString(Conversation.serializer(), conversation)
        assertEquals(conversation, JudeJson.decodeFromString(Conversation.serializer(), encoded))
    }
}
