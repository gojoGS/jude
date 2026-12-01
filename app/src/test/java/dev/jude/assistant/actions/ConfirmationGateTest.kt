package dev.jude.assistant.actions

import android.os.Looper
import dev.jude.assistant.conversation.DetailFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A timeout or a closed screen is not the user declining the sheet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConfirmationGateTest {

    private val request = ConfirmationRequest(
        title = "Change a calendar event",
        summary = "The event is changed on this phone's calendar.",
        kind = "Calendar",
        fields = listOf(DetailFact("Event", "Dentist")),
        note = "",
        allowLabel = "Save",
    )

    private class FakeHost : ConfirmationGate.Host {
        var answer: ((Boolean) -> Unit)? = null

        override fun showConfirmation(request: ConfirmationRequest, onResult: (Boolean) -> Unit) {
            answer = onResult
        }

        override fun dismissConfirmation() {
            answer = null
        }
    }

    @Test
    fun `cancel answers the sheet`() {
        val host = FakeHost()
        ConfirmationGate.attach(host)
        var result: Pair<Boolean, Boolean>? = null
        assertTrue(
            ConfirmationGate.request(request) { allowed, answered ->
                result = allowed to answered
            },
        )

        host.answer!!.invoke(false)

        assertEquals(false to true, result)
        ConfirmationGate.detach(host)
    }

    @Test
    fun `a sheet that times out has no answer`() {
        val host = FakeHost()
        ConfirmationGate.attach(host)
        var result: Pair<Boolean, Boolean>? = null
        assertTrue(
            ConfirmationGate.request(request, timeoutMs = 1) { allowed, answered ->
                result = allowed to answered
            },
        )

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2))

        assertEquals(false to false, result)
        ConfirmationGate.detach(host)
    }

    @Test
    fun `leaving the screen has no answer`() {
        val host = FakeHost()
        ConfirmationGate.attach(host)
        var result: Pair<Boolean, Boolean>? = null
        assertTrue(
            ConfirmationGate.request(request) { allowed, answered ->
                result = allowed to answered
            },
        )

        ConfirmationGate.detach(host)

        assertEquals(false to false, result)
    }
}
