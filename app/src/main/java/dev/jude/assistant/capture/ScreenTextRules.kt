package dev.jude.assistant.capture


import dev.jude.contracts.ScreenLimits
import java.util.Locale

/**
 * One accessibility node reduced to the fields the capture rules need. The service adapts a real
 * [android.view.accessibility.AccessibilityNodeInfo] tree into this shape, so traversal, stripping,
 * and caps stay pure and unit-testable without a device.
 *
 * [hint] and [description] are never emitted as visible text; they only help recognise a one-time
 * code field that should be skipped whole.
 */
internal data class ScreenNode(
    val text: String? = null,
    val hint: String? = null,
    val description: String? = null,
    val className: String? = null,
    val isPassword: Boolean = false,
    val isEditable: Boolean = false,
    val isVisible: Boolean = true,
    val children: List<ScreenNode> = emptyList(),
)

internal enum class ScreenCaptureStatus {
    /** Visible text was collected. */
    CAPTURED,

    /** The app had no readable text, or the window could not be reached. */
    EMPTY,

    /** The user opted this app out. */
    BLOCKED,

    /** Jude cannot read its own window. */
    OWN_APP,
}

/** What one on-demand capture produced; it lives in memory for one turn and is never persisted. */
internal data class ScreenCaptureResult(
    val status: ScreenCaptureStatus,
    val appLabel: String = "",
    val packageName: String = "",
    val text: String = "",
) {
    val hasText: Boolean get() = status == ScreenCaptureStatus.CAPTURED && text.isNotEmpty()
}

/**
 * Pure screen-text rules: pre-order traversal, password and one-time-code stripping, whitespace
 * collapse, and hard node and character caps. The traversal is deterministic so the same window
 * always produces the same prompt.
 */
internal object ScreenTextRules {

    /** Hard cap shared with the backend contract; a pathological page cannot crowd out the turn. */
    const val MAX_CHARS = ScreenLimits.MAX_TEXT_CHARS

    /** Nodes inspected, not just emitted, so a huge tree still finishes quickly. */
    const val MAX_NODES = 400

    const val MAX_LABEL_CHARS = ScreenLimits.MAX_LABEL_CHARS
    const val MAX_PACKAGE_CHARS = ScreenLimits.MAX_PACKAGE_CHARS
    const val MAX_BLOCKED_APPS = 50

    /** Deep enough for real app hierarchies while bounding a malformed or looping tree. */
    const val MAX_DEPTH = 40

    private val WHITESPACE = Regex("\\s+")

    /** Fields whose hint or label names a code that must never leave the app. */
    private val CODE_FIELD = Regex(
        "(?i)\\b(otp|one[- ]?time(?: code| password)?|2fa|two[- ]?factor|" +
            "verification code|security code|authentication code|auth code|sms code|passcode)\\b",
    )

    private val DIGITS = Regex("\\d{4,8}")

    /**
     * Collects [root], or explains why it did not. [blockedPackages] is the user's opt-out set and
     * [ownPackage] is Jude's package, which is always refused because its own UI is not the subject.
     */
    fun capture(
        packageName: String,
        appLabel: String,
        root: ScreenNode?,
        blockedPackages: Set<String>,
        ownPackage: String,
    ): ScreenCaptureResult {
        val pkg = packageName.trim().take(MAX_PACKAGE_CHARS)
        val label = cleanLabel(appLabel, pkg)
        if (pkg.isEmpty()) {
            return ScreenCaptureResult(ScreenCaptureStatus.EMPTY, appLabel = label)
        }
        if (pkg == ownPackage) {
            return ScreenCaptureResult(ScreenCaptureStatus.OWN_APP, label, pkg)
        }
        if (blockedPackages.any { it.equals(pkg, ignoreCase = true) }) {
            return ScreenCaptureResult(ScreenCaptureStatus.BLOCKED, label, pkg)
        }
        val text = root?.let(::collect)?.trim().orEmpty()
        return if (text.isEmpty()) {
            ScreenCaptureResult(ScreenCaptureStatus.EMPTY, label, pkg)
        } else {
            ScreenCaptureResult(ScreenCaptureStatus.CAPTURED, label, pkg, text)
        }
    }

    /** Visible text in pre-order traversal order, capped by node count, depth, and characters. */
    fun collect(root: ScreenNode): String {
        val out = StringBuilder()
        val visited = intArrayOf(0)
        visit(root, 0, visited, out)
        return out.toString()
    }

    private fun visit(node: ScreenNode, depth: Int, visited: IntArray, out: StringBuilder) {
        if (out.length >= MAX_CHARS) return
        if (depth > MAX_DEPTH || visited[0] >= MAX_NODES) return
        visited[0]++
        if (!node.isVisible) return
        // A password field and everything under it is never text Jude may read.
        if (node.isPassword) return
        if (looksLikeCode(node)) return

        val text = node.text?.let(::collapse).orEmpty()
        if (text.isNotEmpty()) {
            if (out.isNotEmpty()) out.append('\n')
            val remaining = MAX_CHARS - out.length
            out.append(text.take(remaining))
        }
        for (child in node.children) {
            if (out.length >= MAX_CHARS || visited[0] >= MAX_NODES) return
            visit(child, depth + 1, visited, out)
        }
    }

    /**
     * A one-time-code field is skipped whole. A generic numeric value alone is not enough: an
     * amount or a year must still be readable, so the hint, label, or class must name a code.
     */
    private fun looksLikeCode(node: ScreenNode): Boolean {
        val labels = listOfNotNull(node.hint, node.description, node.className)
        val named = labels.any { CODE_FIELD.containsMatchIn(it) }
        if (!named) return false
        val value = node.text?.trim().orEmpty()
        return node.isEditable || value.isEmpty() || DIGITS.matches(value)
    }

    private fun collapse(value: String): String =
        value.replace(WHITESPACE, " ").trim()

    private fun cleanLabel(appLabel: String, packageName: String): String =
        appLabel.replace(WHITESPACE, " ").trim()
            .take(MAX_LABEL_CHARS)
            .ifEmpty { packageName.take(MAX_LABEL_CHARS) }

    /**
     * Keeps a stored opt-out list small and harmless: trimmed, non-blank, case-insensitively
     * distinct, and capped. The first spelling of a package wins.
     */
    fun sanitizePackages(packages: Iterable<String>): Set<String> {
        val seen = HashSet<String>()
        val out = LinkedHashSet<String>()
        for (raw in packages) {
            if (out.size >= MAX_BLOCKED_APPS) break
            val value = raw.trim().take(MAX_PACKAGE_CHARS)
            if (value.isEmpty()) continue
            if (!seen.add(value.lowercase(Locale.US))) continue
            out += value
        }
        return out
    }
}
