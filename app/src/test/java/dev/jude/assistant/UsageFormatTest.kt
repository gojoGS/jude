package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageFormatTest {

    @Test
    fun `tokens are compact and keep one useful decimal`() {
        assertEquals("0", UsageFormat.compactTokens(0))
        assertEquals("950", UsageFormat.compactTokens(950))
        assertEquals("1k", UsageFormat.compactTokens(1_000))
        assertEquals("12.4k", UsageFormat.compactTokens(12_400))
        assertEquals("12k", UsageFormat.compactTokens(12_000))
        assertEquals("1.2M", UsageFormat.compactTokens(1_200_000))
    }

    @Test
    fun `zero or impossible cost is never shown`() {
        assertNull(UsageFormat.cost(0.0))
        assertNull(UsageFormat.cost(-1.0))
        assertNull(UsageFormat.cost(Double.NaN))
        assertNull(UsageFormat.cost(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `cost keeps enough precision for sub-cent turns`() {
        assertEquals("\$1.50", UsageFormat.cost(1.5))
        assertEquals("\$0.12", UsageFormat.cost(0.12))
        assertEquals("\$0.0031", UsageFormat.cost(0.0031))
        assertEquals("\$0.00005", UsageFormat.cost(0.00005))
        assertEquals("<\$0.0001", UsageFormat.cost(0.000000001))
    }

    @Test
    fun `reply line joins prompt, output, and cost`() {
        assertEquals(
            "12k in · 340 out · \$0.0031",
            UsageFormat.replyLine(
                TurnUsage(costUsd = 0.0031, inputTokens = 12_000, outputTokens = 340),
            ),
        )
    }

    @Test
    fun `cached input counts toward the prompt size`() {
        assertEquals(
            "2.3k in · 3 out",
            UsageFormat.replyLine(
                TurnUsage(inputTokens = 97, outputTokens = 3, cachedInputTokens = 2_176),
            ),
        )
    }

    @Test
    fun `a zero-cost provider still gets a token line`() {
        assertEquals(
            "2.3k in · 3 out",
            UsageFormat.replyLine(TurnUsage(inputTokens = 2_259, outputTokens = 3)),
        )
    }

    @Test
    fun `cost-only and empty usage behave`() {
        assertEquals("\$0.0031", UsageFormat.replyLine(TurnUsage(costUsd = 0.0031)))
        assertNull(UsageFormat.replyLine(null))
        assertNull(UsageFormat.replyLine(TurnUsage()))
    }

    @Test
    fun `conversation total prefers cost and falls back to tokens`() {
        assertEquals("\$0.0031", UsageFormat.conversationTotal(0.0031, 12_000, 340))
        assertEquals("12.3k tokens", UsageFormat.conversationTotal(0.0, 12_000, 340))
        assertNull(UsageFormat.conversationTotal(0.0, 0, 0))
    }
}
