package dev.jude.assistant.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.jude.assistant.actions.AppLabel
import kotlinx.coroutines.delay


/**
 * Reads the visible text of the app behind Jude only when [captureCurrent] is called from an
 * explicit user action. It keeps no text history and has no background loop: the service being
 * connected is the grant, not a running capture. The only state it remembers is the last
 * application window reference (plus its package name) that had focus, so the Quick Settings tile
 * can still select the app the user just left once the shade covers it. The window's content is
 * read only at capture time; no node tree is retained.
 *
 * The active window is Jude itself by the time the user taps Read screen, so the topmost visible
 * application window that is not Jude is treated as the subject. [windows] needs the
 * `flagRetrieveInteractiveWindows` metadata flag.
 */
class ScreenReaderService : AccessibilityService() {

    @Volatile
    private var lastAppWindow: AccessibilityWindowInfo? = null

    /** The package of [lastAppWindow], read while the window still exposes a root. */
    @Volatile
    private var lastAppPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        rememberActiveAppWindow()
    }

    /**
     * A window-state change only updates which application window is in front. No text and no node
     * tree is copied here; the tile reads that window's content later, on the user's tap.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        rememberActiveAppWindow()
    }

    /** Records the focused application window when the service (re)connects or an app gains focus. */
    private fun rememberActiveAppWindow() {
        val window = runCatching {
            windows.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
            }
        }.getOrNull() ?: return
        val pkg = windowPackage(window) ?: return
        if (pkg == packageName) return
        lastAppWindow = window
        lastAppPackage = pkg
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        lastAppWindow = null
        lastAppPackage = null
        super.onDestroy()
    }

    /** Dismisses the Quick Settings shade so the app behind it becomes the active window again. */
    private fun dismissShade() {
        runCatching { performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }
    }

    /** Runs off the caller's thread and returns a bounded, in-memory result. */
    private fun captureNow(preferLast: Boolean): ScreenCaptureResult {
        val ownPackage = packageName
        val target = targetWindow(ownPackage, preferLast)
            ?: return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        val root = runCatching { target.root }.getOrNull()
            ?: return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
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
     * active third-party window wins, otherwise the first visible one behind Jude does. The tile
     * may ask for the last focused app instead, because an expanded shade can hide that window
     * from the interactive list.
     */
    private fun targetWindow(ownPackage: String, preferLast: Boolean): AccessibilityWindowInfo? {
        val available = runCatching { windows }.getOrNull() ?: return null
        val candidates = available.filter { window ->
            window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                windowPackage(window)?.let { it != ownPackage } == true
        }
        candidates.firstOrNull { it.isActive }?.let { return it }
        if (preferLast) {
            lastAppWindow?.let { window ->
                if (lastAppPackage?.let { it != ownPackage } == true) return window
            }
        }
        return candidates.firstOrNull()
    }

    private fun windowPackage(window: AccessibilityWindowInfo): String? = runCatching {
        window.root?.packageName?.toString()
    }.getOrNull()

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
        internal fun captureCurrent(): ScreenCaptureResult = capture(preferLast = false)

        /**
         * The Quick Settings tile path. The expanded shade can hide the app from the interactive
         * window list, so the shade is dismissed and the now-active app is read a moment later.
         * The user tapped the tile to read that app, and Jude is launched only after the capture.
         *
         * Dismissing the shade does not hand focus back at once: some OEM skins keep the shade
         * window focused while it animates away (about 0.5-0.6 s on MIUI/HyperOS), so the app
         * window only becomes readable after that. The retries therefore cover ~2 s, enough for a
         * slow shade animation without blocking the caller.
         */
        internal suspend fun captureTile(): ScreenCaptureResult {
            val service = instance ?: return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
            service.captureSafely(preferLast = true)
                .takeUnless { it.status == ScreenCaptureStatus.EMPTY }
                ?.let { return it }
            service.dismissShade()
            repeat(SHADE_RETRIES) {
                delay(SHADE_RETRY_MS)
                service.captureSafely(preferLast = false)
                    .takeUnless { it.status == ScreenCaptureStatus.EMPTY }
                    ?.let { return it }
            }
            return ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        }

        private fun ScreenReaderService.captureSafely(preferLast: Boolean): ScreenCaptureResult =
            runCatching { captureNow(preferLast) }
                .getOrDefault(ScreenCaptureResult(ScreenCaptureStatus.EMPTY))

        private fun capture(preferLast: Boolean): ScreenCaptureResult = runCatching {
            instance?.captureNow(preferLast) ?: ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        }.getOrDefault(ScreenCaptureResult(ScreenCaptureStatus.EMPTY))

        /** Post-dismissal attempts; 20 x 100 ms covers ~2 s of shade animation. */
        private const val SHADE_RETRIES = 20

        /**
         * Pause between post-dismissal attempts. Some OEM skins only make the app window active
         * ~0.5-0.6 s after the shade is dismissed, so a short window would always read EMPTY.
         */
        private const val SHADE_RETRY_MS = 100L
    }
}
