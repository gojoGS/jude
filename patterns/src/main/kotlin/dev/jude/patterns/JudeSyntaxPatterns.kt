package dev.jude.patterns

import io.github.gojogs.patterns.PatternProvider
import io.github.gojogs.patterns.TreePattern
import io.github.gojogs.patterns.treePattern

/** Syntax-tier gates: text-level matches that need no classpath. */
class JudeSyntaxPatterns : PatternProvider {

    override fun patterns(): List<TreePattern> = listOf(themeStoreRead)

    companion object {
        /**
         * The text gate counts every `ThemeStore.current(` against a global budget. This one names
         * the holders that may read the store, so a read inside a holder costs no budget and a
         * read anywhere else fails regardless of how many other sites exist. The repository hands
         * the stored value to the UI, and MainActivity applies it before Compose starts.
         */
        val themeStoreRead = treePattern("theme_store_reads") {
            call {
                receiver = name("ThemeStore")
                callee = name("current")
            }
            exclude {
                enclosingClass(
                    "JudeActivity",
                    "JudeSkin",
                    "ThemeActivity",
                    "JudeSession",
                    "MainActivity",
                    "SettingsRepository",
                )
            }
            report("Read the theme through the applied skin, not the store.")
        }
    }
}
