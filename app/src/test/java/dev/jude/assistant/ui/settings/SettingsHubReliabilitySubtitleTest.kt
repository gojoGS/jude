package dev.jude.assistant.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsHubReliabilitySubtitleTest {

    @Test
    fun `a regression is shown even when every check still reads ready`() {
        assertEquals(
            ReliabilitySubtitle.Regressed,
            reliabilitySubtitle(ready = 4, regressed = true),
        )
    }

    @Test
    fun `without a regression the ready count is kept`() {
        assertEquals(
            ReliabilitySubtitle.Ready(2),
            reliabilitySubtitle(ready = 2, regressed = false),
        )
    }
}
