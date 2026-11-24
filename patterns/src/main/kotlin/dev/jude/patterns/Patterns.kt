package dev.jude.patterns

import io.github.gojogs.patterns.TreePattern
import io.github.gojogs.patterns.psi.PsiSyntaxEngine
import io.github.gojogs.patterns.treePattern
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * The theme gate from `scripts/check-patterns.sh`, expressed as an AST pattern.
 *
 * The regex version counts textual matches against a global budget. This one names the holders
 * that may read the store, so a comment or a new read inside a holder needs no budget edit.
 */
val themeStoreRead: TreePattern = treePattern("theme_store_reads") {
    call {
        receiver = name("ThemeStore")
        callee = name("current")
    }
    exclude {
        enclosingClass("JudeActivity", "JudeSkin", "ThemeActivity", "JudeSession")
    }
    report("Read the theme through the applied skin, not the store.")
}

fun main(args: Array<String>) {
    val root = Path.of(args.firstOrNull() ?: "app/src/main/java")
    val findings = PsiSyntaxEngine().use { engine ->
        engine.check(listOf(themeStoreRead), listOf(root))
    }
    findings.forEach { finding ->
        println("${finding.file}:${finding.line}:${finding.column} ${finding.ruleId} ${finding.message}")
    }
    val noun = if (findings.size == 1) "finding" else "findings"
    println("${findings.size} $noun")
    if (findings.isNotEmpty()) exitProcess(1)
}
