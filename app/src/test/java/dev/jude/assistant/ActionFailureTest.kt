package dev.jude.assistant

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import dev.jude.assistant.actions.ActionFailure
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.backend.SpotifyApi
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

/** Pins the exception-to-result translation that every phone tool now shares. */
class ActionFailureTest {

    private fun failure(
        error: Exception,
        tool: String = "open_url",
        debug: Boolean = false,
    ): ActionResult = ActionFailure.of(error, tool, debug)

    @Test
    fun `security names the permission and keeps the settings guidance`() {
        assertEquals(
            "Android blocked the contacts lookup. Grant contacts access in Jude settings, Actions, Access.",
            failure(SecurityException("denied"), tool = "search_contacts").message,
        )
        assertEquals(
            "Android blocked media access. Open Jude settings, Actions, Access, and turn on notification access for Jude.",
            failure(SecurityException("denied"), tool = "media_control").message,
        )
        assertEquals(
            "Android blocked Do Not Disturb. Open Jude settings, Actions, Access, and grant DND access.",
            failure(SecurityException("denied"), tool = "set_dnd").message,
        )
        assertEquals(
            "Android blocked notification access. Open Jude settings, Actions, Access, and turn on notification access for Jude.",
            failure(SecurityException("denied"), tool = "list_notifications").message,
        )
        assertEquals(
            "Android blocked opening Spotify: denied",
            failure(SecurityException("denied"), tool = "spotify_open").message,
        )
        assertEquals(
            "Android blocked that action: denied",
            failure(SecurityException("denied"), tool = "open_url").message,
        )
    }

    @Test
    fun `missing app copy is kept for intents and Spotify`() {
        val expected = "No app on the phone can handle that action."
        assertEquals(expected, failure(ActivityNotFoundException()).message)
        assertEquals(expected, failure(PackageManager.NameNotFoundException("app")).message)
        assertEquals(
            "Spotify is not installed on this phone.",
            failure(ActivityNotFoundException(), tool = "spotify_search").message,
        )
    }

    @Test
    fun `network failures use the existing network and Spotify copy`() {
        assertEquals(
            "Could not reach the network: connection reset",
            failure(IOException("connection reset"), tool = "read_sms").message,
        )
        assertEquals(
            "Could not reach the network: timed out",
            failure(SocketTimeoutException("timed out"), tool = "device_status").message,
        )
        assertEquals(
            "Could not reach Spotify: IOException.",
            failure(IOException("socket closed"), tool = "spotify_play").message,
        )
        assertEquals(
            "Could not reach the network: unknown error",
            failure(IOException()).message,
        )
    }

    @Test
    fun `invalid arguments are reported per tool`() {
        assertEquals(
            "Invalid arguments for set_volume: percent out of range",
            failure(IllegalArgumentException("percent out of range"), tool = "set_volume").message,
        )
        assertEquals(
            "Invalid arguments for media_control: no active session",
            failure(IllegalStateException("no active session"), tool = "media_control").message,
        )
    }

    @Test
    fun `unsupported features name the feature`() {
        assertEquals(
            "This phone does not support the flashlight.",
            failure(UnsupportedOperationException(), tool = "control_torch").message,
        )
        assertEquals(
            "This phone does not support media control: no transport controls",
            failure(UnsupportedOperationException("no transport controls"), tool = "media_status").message,
        )
    }

    @Test
    fun `Spotify API failures keep their spoken message`() {
        assertEquals(
            "Spotify has no active device. Open Spotify on the phone and start a song once, then try again.",
            failure(
                SpotifyApi.ApiException(
                    "Spotify has no active device. Open Spotify on the phone and start a song once, then try again.",
                ),
                tool = "spotify_play",
            ).message,
        )
        assertEquals(
            "Spotify status failed.",
            failure(SpotifyApi.ApiException(""), tool = "spotify_status").message,
        )
    }

    @Test
    fun `unexpected failures have one generic result in release`() {
        val result = failure(RuntimeException("boom"), tool = "set_timer")
        assertFalse(result.ok)
        assertEquals("failed: RuntimeException: boom", result.message)
    }

    @Test
    fun `unexpected failures rethrow in debug`() {
        val error = RuntimeException("programming error")
        val caught = runCatching { ActionFailure.of(error, "set_timer", debug = true) }.exceptionOrNull()
        assertSame(error, caught)
    }

    @Test
    fun `expected failures do not rethrow in debug`() {
        val result = ActionFailure.of(SecurityException("denied"), "search_contacts", debug = true)
        assertFalse(result.ok)
        assertEquals(
            "Android blocked the contacts lookup. Grant contacts access in Jude settings, Actions, Access.",
            result.message,
        )
    }
}
