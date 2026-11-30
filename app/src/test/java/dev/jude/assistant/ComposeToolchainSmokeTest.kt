package dev.jude.assistant

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Toolchain smoke test: proves the Compose compiler, the BOM, and Robolectric agree. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposeToolchainSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `compose renders on the JVM`() {
        compose.setContent {
            Box(Modifier.fillMaxSize()) { Text("jude") }
        }
        compose.onNodeWithText("jude").assertExists()
    }
}
