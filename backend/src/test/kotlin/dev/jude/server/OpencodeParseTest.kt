package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OpencodeParseTest {

    private fun fixture(name: String): JsonObject {
        val text = checkNotNull(javaClass.classLoader.getResource(name)) { "missing fixture $name" }
            .readText()
        return JudeJson.decodeFromString(text)
    }

    @Test
    fun `turn usage sums every assistant message after the start`() {
        val usage = assistantUsage(fixture("opencode-messages.json"), sinceMs = 1_500)

        assertEquals(
            UsageStats(
                costUsd = 0.0031,
                inputTokens = 2_356,
                outputTokens = 6,
                cachedInputTokens = 2_176,
            ),
            usage,
        )
    }

    @Test
    fun `a zero cost with tokens is still reported`() {
        val usage = assistantUsage(fixture("opencode-messages.json"), sinceMs = 2_500)

        assertEquals(
            UsageStats(
                costUsd = 0.0,
                inputTokens = 97,
                outputTokens = 3,
                cachedInputTokens = 2_176,
            ),
            usage,
        )
    }

    @Test
    fun `assistant messages without usage do not invent numbers`() {
        val response = JudeJson.decodeFromString<JsonObject>(
            """{"data":[{"id":"m","type":"assistant","time":{"created":1000}}]}""",
        )
        assertNull(assistantUsage(response, sinceMs = 0))
    }

    @Test
    fun `no assistant message in range is null`() {
        assertNull(assistantUsage(fixture("opencode-messages.json"), sinceMs = 3_500))
    }

    @Test
    fun `a missing data array is null`() {
        assertNull(assistantUsage(null, sinceMs = 0))
        assertNull(assistantUsage(JsonObject(emptyMap()), sinceMs = 0))
    }

    @Test
    fun `model list keeps enabled chat models only`() {
        val response = JudeJson.decodeFromString<JsonObject>(
            """
            {"data":[
              {"id":"deepseek-v4.1-flash","providerID":"opencode-go","name":"DeepSeek V4.1 Flash","type":"chat","enabled":true,"capabilities":{"tools":true}},
              {"id":"image-model","providerID":"opencode-go","name":"Image","type":"image","enabled":true},
              {"id":"disabled-chat","providerID":"opencode-go","name":"Off","type":"chat","enabled":false},
              {"id":"text-only","providerID":"opencode-go","name":"No tools","type":"chat","enabled":true,"capabilities":{"tools":false}}
            ]}
            """.trimIndent(),
        )

        val models = checkNotNull(modelOptions(response))
        assertEquals(1, models.size)
        assertEquals("opencode-go", models.single().providerID)
        assertEquals("deepseek-v4.1-flash", models.single().id)
    }

    @Test
    fun `agent lookup reads the pinned model and steps`() {
        val response = JudeJson.decodeFromString<JsonObject>(
            """
            {"data":[
              {"id":"build","name":"Build","mode":"primary"},
              {"id":"jude","name":"Jude","mode":"primary","model":{"id":"deepseek-v4.1-flash","providerID":"opencode-go"},"steps":6}
            ]}
            """.trimIndent(),
        )

        val agent = checkNotNull(agentDetails(response, "jude"))
        assertEquals(ModelSelection("opencode-go", "deepseek-v4.1-flash"), agent.model)
        assertEquals(6, agent.steps)
        assertNull(agentDetails(response, "missing"))
    }
}
