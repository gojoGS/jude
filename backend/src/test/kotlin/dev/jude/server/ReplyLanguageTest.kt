package dev.jude.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplyLanguageTest {
    @Test
    fun `english pins english`() {
        val directive = replyLanguageDirective("en")
        assertEquals(true, directive?.contains("reply in English"))
        assertEquals(true, directive?.contains("must be in English"))
    }

    @Test
    fun `hungarian pins hungarian`() {
        val directive = replyLanguageDirective("hu")
        assertEquals(true, directive?.contains("reply in Hungarian"))
    }

    @Test
    fun `regional codes use their language`() {
        assertTrue(replyLanguageDirective("en-GB")!!.contains("English"))
        assertTrue(replyLanguageDirective("HU-hu")!!.contains("Hungarian"))
    }

    @Test
    fun `unknown and missing codes add no directive`() {
        assertNull(replyLanguageDirective(null))
        assertNull(replyLanguageDirective(""))
        assertNull(replyLanguageDirective("de"))
    }
}
