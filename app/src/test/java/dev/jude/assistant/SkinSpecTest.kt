package dev.jude.assistant

import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.SkinSpec
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The skin's per-theme values are an exhaustive `when` with no `else`; this walks every entry so a
 * new theme cannot be added without a complete, sane spec. Pure JVM: no Context, no Android runtime.
 */
class SkinSpecTest {

    @Test
    fun `every theme resolves a complete skin spec`() {
        for (theme in JudeTheme.entries) {
            val spec = SkinSpec.of(theme)

            assertTrue(
                "${theme.id}: greeting size ${spec.greetingSizeSp}",
                spec.greetingSizeSp in 18f..32f,
            )
            assertTrue(
                "${theme.id}: orb core scale ${spec.orbCoreScale}",
                spec.orbCoreScale > 0f && spec.orbCoreScale <= 1f,
            )
            // Enumerated so a spec that forgot to name a body cannot pass by accident.
            assertTrue(
                "${theme.id}: orb body",
                spec.orbBody in SkinSpec.OrbBody.entries,
            )
        }
    }
}
