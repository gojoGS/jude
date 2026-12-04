package dev.jude.assistant.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ObtainiumSourceTest {

    @Test
    fun `add intent opens Obtainium with the Jude repository`() {
        val intent = ObtainiumSource.addIntent()

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(
            "obtainium://add/https://github.com/gojoGS/jude",
            intent.data.toString(),
        )
    }

    @Test
    fun `releases intent opens the latest GitHub release`() {
        val intent = ObtainiumSource.releasesIntent()

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(
            "https://github.com/gojoGS/jude/releases/latest",
            intent.data.toString(),
        )
    }

    @Test
    fun `open reports a phone without Obtainium`() {
        val phone = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException("no Obtainium")
            }
        }

        assertFalse(ObtainiumSource.open(phone, ObtainiumSource.addIntent()))
    }

    @Test
    fun `open forwards the intent when a handler exists`() {
        val started = mutableListOf<Intent>()
        val phone = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun startActivity(intent: Intent) {
                started += intent
            }
        }
        val intent = ObtainiumSource.releasesIntent()

        assertTrue(ObtainiumSource.open(phone, intent))
        assertEquals(listOf(intent), started)
    }
}
