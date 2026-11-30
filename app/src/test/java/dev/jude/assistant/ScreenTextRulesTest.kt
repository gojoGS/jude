package dev.jude.assistant

import dev.jude.assistant.capture.ScreenCaptureStatus
import dev.jude.assistant.capture.ScreenNode
import dev.jude.assistant.capture.ScreenTextRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextRulesTest {

    private fun node(
        text: String? = null,
        children: List<ScreenNode> = emptyList(),
        password: Boolean = false,
        editable: Boolean = false,
        visible: Boolean = true,
        hint: String? = null,
        description: String? = null,
    ) = ScreenNode(
        text = text,
        hint = hint,
        description = description,
        isPassword = password,
        isEditable = editable,
        isVisible = visible,
        children = children,
    )

    private fun capture(
        root: ScreenNode?,
        packageName: String = "com.example.app",
        label: String = "Example",
        blocked: Set<String> = emptySet(),
        own: String = "dev.jude.assistant",
    ) = ScreenTextRules.capture(packageName, label, root, blocked, own)

    @Test
    fun `collects visible text in traversal order`() {
        val root = node(
            text = "Header",
            children = listOf(
                node(text = "First", children = listOf(node(text = "Nested"))),
                node(text = "Second"),
            ),
        )

        assertEquals("Header\nFirst\nNested\nSecond", ScreenTextRules.collect(root))
    }

    @Test
    fun `collapses whitespace and keeps one line per node`() {
        val root = node(
            text = "  Amount \n\n due  ",
            children = listOf(node(text = "Pay\tby   Friday")),
        )

        assertEquals("Amount due\nPay by Friday", ScreenTextRules.collect(root))
    }

    @Test
    fun `password field and its subtree are skipped`() {
        val root = node(
            text = "Login",
            children = listOf(
                node(text = "user@example.com"),
                node(text = "hunter2", password = true, children = listOf(node(text = "secret child"))),
                node(text = "Sign in"),
            ),
        )

        val text = ScreenTextRules.collect(root)
        assertEquals("Login\nuser@example.com\nSign in", text)
        assertFalse(text.contains("hunter2"))
        assertFalse(text.contains("secret child"))
    }

    @Test
    fun `non-password editable fields keep their current value`() {
        val root = node(
            text = "Checkout",
            children = listOf(node(text = " 2 tickets ", editable = true)),
        )

        assertEquals("Checkout\n2 tickets", ScreenTextRules.collect(root))
    }

    @Test
    fun `one-time-code fields are skipped whole`() {
        val root = node(
            text = "Verify",
            children = listOf(
                node(text = "123456", editable = true, hint = "Enter the 6-digit verification code"),
                node(text = "Resend code"),
            ),
        )

        assertEquals("Verify\nResend code", ScreenTextRules.collect(root))
    }

    @Test
    fun `a numeric amount is not mistaken for a code`() {
        val root = node(text = "42,000 Ft", editable = true, hint = "Amount")

        assertEquals("42,000 Ft", ScreenTextRules.collect(root))
    }

    @Test
    fun `invisible nodes and their subtree are skipped`() {
        val root = node(
            text = "Visible",
            children = listOf(
                node(text = "Hidden", visible = false, children = listOf(node(text = "Also hidden"))),
                node(text = "Shown"),
            ),
        )

        assertEquals("Visible\nShown", ScreenTextRules.collect(root))
    }

    @Test
    fun `character cap is exact`() {
        val text = ScreenTextRules.collect(node(text = "x".repeat(ScreenTextRules.MAX_CHARS + 100)))

        assertEquals(ScreenTextRules.MAX_CHARS, text.length)
        assertTrue(text.all { it == 'x' })
    }

    @Test
    fun `adjoining nodes stop at the character cap`() {
        val root = node(
            text = "a".repeat(ScreenTextRules.MAX_CHARS - 2),
            children = listOf(node(text = "b".repeat(50)), node(text = "never")),
        )

        val text = ScreenTextRules.collect(root)
        assertEquals(ScreenTextRules.MAX_CHARS, text.length)
        // The newline and one 'b' fill the two remaining characters; the second child never starts.
        assertTrue(text.takeLast(20), text.endsWith("a\nb"))
        assertFalse(text.contains("never"))
    }

    @Test
    fun `node cap bounds a wide tree`() {
        val children = (1..ScreenTextRules.MAX_NODES + 20).map { node(text = "n$it") }
        val text = ScreenTextRules.collect(node(text = "root", children = children))

        // root consumed one node, so at most MAX_NODES - 1 children are emitted.
        assertEquals(ScreenTextRules.MAX_NODES, text.lines().size)
        assertFalse(text.contains("n${ScreenTextRules.MAX_NODES}"))
    }

    @Test
    fun `depth cap bounds a deep tree`() {
        var root = node(text = "leaf")
        repeat(ScreenTextRules.MAX_DEPTH + 5) { root = node(text = "d", children = listOf(root)) }

        val text = ScreenTextRules.collect(root)
        assertEquals(ScreenTextRules.MAX_DEPTH + 1, text.lines().size)
    }

    @Test
    fun `blocked package returns no text`() {
        val result = capture(
            node(text = "bank balance"),
            packageName = "com.bank.app",
            label = "Bank",
            blocked = setOf("com.bank.app"),
        )

        assertEquals(ScreenCaptureStatus.BLOCKED, result.status)
        assertFalse(result.hasText)
        assertEquals("Bank", result.appLabel)
    }

    @Test
    fun `own package is never read`() {
        val result = capture(
            node(text = "Jude's own transcript"),
            packageName = "dev.jude.assistant",
            label = "Jude",
        )

        assertEquals(ScreenCaptureStatus.OWN_APP, result.status)
        assertFalse(result.hasText)
    }

    @Test
    fun `empty readable text is reported as empty`() {
        assertEquals(ScreenCaptureStatus.EMPTY, capture(node(text = "  ")).status)
        assertEquals(ScreenCaptureStatus.EMPTY, capture(null).status)
    }

    @Test
    fun `a successful capture carries the app label and bounded text`() {
        val result = capture(node(text = "Read me"), label = "Chrome")

        assertEquals(ScreenCaptureStatus.CAPTURED, result.status)
        assertTrue(result.hasText)
        assertEquals("Chrome", result.appLabel)
        assertEquals("Read me", result.text)
    }

    @Test
    fun `blocked package list is sanitized and capped`() {
        val packages = listOf("  com.bank.app  ", "", "COM.BANK.APP", "com.other") +
            (1..ScreenTextRules.MAX_BLOCKED_APPS + 10).map { "com.app$it" }

        val sanitized = ScreenTextRules.sanitizePackages(packages)

        assertEquals(ScreenTextRules.MAX_BLOCKED_APPS, sanitized.size)
        assertTrue(sanitized.contains("com.bank.app"))
        assertTrue(sanitized.contains("com.other"))
    }
}
