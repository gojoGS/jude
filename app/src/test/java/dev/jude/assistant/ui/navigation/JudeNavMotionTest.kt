package dev.jude.assistant.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class JudeNavMotionTest {

    @Test
    fun `forward navigation slides from the end`() {
        val plan = slidePlan(
            initial = JudeRoute.Conversation(),
            target = JudeRoute.Settings,
            isPop = false,
        )
        assertEquals(JudeSlidePlan(enterSign = 1, exitSign = -1), plan)
    }

    @Test
    fun `pop reverses the forward slide`() {
        val plan = slidePlan(
            initial = JudeRoute.Settings,
            target = JudeRoute.Conversation(),
            isPop = true,
        )
        assertEquals(JudeSlidePlan(enterSign = -1, exitSign = 1), plan)
    }

    @Test
    fun `conversation history reveals from the left`() {
        val plan = slidePlan(
            initial = JudeRoute.Conversation(),
            target = JudeRoute.Conversations,
            isPop = false,
        )
        assertEquals(JudeSlidePlan(enterSign = -1, exitSign = 1), plan)
    }

    @Test
    fun `closing conversation history returns to the right`() {
        val plan = slidePlan(
            initial = JudeRoute.Conversations,
            target = JudeRoute.Conversation(),
            isPop = true,
        )
        assertEquals(JudeSlidePlan(enterSign = 1, exitSign = -1), plan)
    }

    @Test
    fun `opening a conversation from history stays a standard push`() {
        val plan = slidePlan(
            initial = JudeRoute.Conversations,
            target = JudeRoute.Conversation("conversation-1"),
            isPop = false,
        )
        assertEquals(JudeSlidePlan(enterSign = 1, exitSign = -1), plan)
    }
}
