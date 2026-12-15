package dev.jude.assistant

import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.MotionEasing
import dev.jude.assistant.theme.SharedMotionSpec
import dev.jude.assistant.theme.SkinSpec
import org.junit.Assert.assertEquals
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
            assertTrue("${theme.id}: shapes positive", spec.shapes.inputDp > 0f)
            assertTrue("${theme.id}: type scale positive", spec.typeScale.body.sizeSp > 0f)
            assertTrue(
                "${theme.id}: screen spacing positive",
                spec.screenSpacing.screenHorizontalDp > 0f,
            )
            assertTrue(
                "${theme.id}: component spacing positive",
                spec.componentSpacing.buttonHorizontalDp > 0f,
            )
        }
    }

    @Test
    fun `shared motion tokens are complete`() {
        val motion = SharedMotionSpec
        assertTrue("push duration", motion.pushDurationMs > 0)
        assertTrue("pop duration", motion.popDurationMs > 0)
        assertTrue("fade duration", motion.fadeDurationMs > 0)
        assertTrue("theme fade duration", motion.themeFadeDurationMs > 0)
        assertTrue("easing ${motion.easing}", motion.easing in MotionEasing.entries)
    }

    @Test
    fun `themes differ in shape, type and spacing tokens`() {
        val specs = JudeTheme.entries.map(SkinSpec::of)
        assertEquals("shape tokens should be theme-specific", specs.size, specs.map { it.shapes }.toSet().size)
        assertEquals(
            "type scales should be theme-specific",
            specs.size,
            specs.map { spec ->
                listOf(
                    spec.typeScale.title,
                    spec.typeScale.display,
                    spec.typeScale.body,
                    spec.typeScale.bodyStrong,
                    spec.typeScale.bodySmall,
                    spec.typeScale.meta,
                    spec.typeScale.section,
                    spec.typeScale.ui,
                )
            }.toSet().size,
        )
        assertEquals(
            "screen spacing should be theme-specific",
            specs.size,
            specs.map { it.screenSpacing }.toSet().size,
        )
        assertEquals(
            "component spacing should be theme-specific",
            specs.size,
            specs.map { it.componentSpacing }.toSet().size,
        )
    }
}
