package dev.jude.assistant.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.jude.assistant.actions.AppLabel


/**
 * Reads the visible text of the app behind Jude only when [captureCurrent] is called from an
 * explicit user action. It intentionally handles no accessibility events, keeps no history, and
 * has no background loop: the service being connected is the grant, not a running capture.
 *
 * The active window is Jude itself by the time the user taps Read screen, so the topmost visible
 * application window that is not Jude is treated as the subject. [windows] needs the
 * `flagRetrieveInteractiveWindows` metadata flag.
 */
class ScreenReaderService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Runs off the caller's thread and returns a bounded, in-memory result. */
    private fun captureNow(): ScreenCaptureResult {
        val ownPackage = packageName
        val target = targetWindow(ownPackage)
            ?: return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        val root = target.root ?: return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        val targetPackage = root.packageName?.toString().orEmpty()
        val label = if (targetPackage.isEmpty()) "" else AppLabel.of(this, targetPackage)
        val model = root.toScreenNode(IntArray(1), 0)
        return ScreenTextRules.capture(
            packageName = targetPackage,
            appLabel = label,
            root = model,
            blockedPackages = ScreenSettings.blockedPackages(this),
            ownPackage = ownPackage,
        )
    }

    /**
     * The topmost non-Jude application window. The list is already ordered front to back; an
     * active third-party window wins, otherwise the first visible one behind Jude does.
     */
    private fun targetWindow(ownPackage: String): AccessibilityWindowInfo? {
        val available = try {
            windows ?: return null
        } catch (e: Exception) {
            return null
        }
        val candidates = available.filter { window ->
            window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                windowPackage(window)?.let { it != ownPackage } == true
        }
        return candidates.firstOrNull { it.isActive } ?: candidates.firstOrNull()
    }

    private fun windowPackage(window: AccessibilityWindowInfo): String? = try {
        window.root?.packageName?.toString()
    } catch (e: Exception) {
        null
    }

    /**
     * Copies the accessibility tree into the pure model. Hidden and password subtrees are cut here
     * as well as in the rules, so the node budget is spent on text that could actually be read.
     */
    private fun AccessibilityNodeInfo.toScreenNode(counter: IntArray, depth: Int): ScreenNode? {
        if (counter[0] >= ScreenTextRules.MAX_NODES || depth > ScreenTextRules.MAX_DEPTH) return null
        counter[0]++
        if (!isVisibleToUser || isPassword) {
            return ScreenNode(isVisible = isVisibleToUser, isPassword = isPassword)
        }
        val children = ArrayList<ScreenNode>(childCount.coerceAtMost(8))
        for (index in 0 until childCount) {
            if (counter[0] >= ScreenTextRules.MAX_NODES) break
            getChild(index)?.toScreenNode(counter, depth + 1)?.let(children::add)
        }
        return ScreenNode(
            text = text?.toString(),
            hint = hintText?.toString(),
            description = contentDescription?.toString(),
            className = className?.toString(),
            isPassword = isPassword,
            isEditable = isEditable,
            isVisible = isVisibleToUser,
            children = children,
        )
    }

    companion object {
        @Volatile
        private var instance: ScreenReaderService? = null

        /** True while the user has the service enabled; the conversation action stays hidden otherwise. */
        fun connected(): Boolean = instance != null

        /** Returns an EMPTY result when the service is not connected; never throws into the UI. */
        internal fun captureCurrent(): ScreenCaptureResult = try {
            instance?.captureNow() ?: ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        } catch (e: Exception) {
            ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        }
    }
}
