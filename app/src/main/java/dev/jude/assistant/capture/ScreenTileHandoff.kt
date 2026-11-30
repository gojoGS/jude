package dev.jude.assistant.capture

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.ui.navigation.JudeRouteNames


/**
 * The one-shot handoff from the Quick Settings tile to the conversation screen.
 *
 * The tile captures the third-party app before Jude comes forward, then this object holds the
 * result in memory and marks the launch it just started. [MainActivity][dev.jude.assistant.platform.MainActivity]
 * claims that marker from the intent, and the conversation consumes it once on resume. A plain
 * launch clears anything left behind, so rotation or a later tap cannot re-attach a capture.
 *
 * The same object carries the notice shown when the tile cannot read at all, so the tile never
 * captures a disabled or disconnected app and the reason lands on the screen-awareness settings.
 */
internal object ScreenTileHandoff {

    const val ACTION_READ_SCREEN = "dev.jude.assistant.action.READ_SCREEN"

    const val EXTRA_SCREEN_TILE = "dev.jude.assistant.extra.SCREEN_TILE"

    const val REQUEST_CODE_TILE = 41_003
    const val REQUEST_CODE_SETTINGS = 41_004

    private const val ROUTE_SCREEN_AWARENESS = "screen_awareness"

    /** What a tile tap may do; a refused tap only opens the settings screen with its reason. */
    enum class Gate { CAPTURE, DISABLED, NO_ACCESS }

    /** Why the tile refused to capture, shown on the screen-awareness screen. */
    enum class Notice { DISABLED, NO_ACCESS }

    @Volatile
    private var staged: ScreenCaptureResult? = null

    @Volatile
    private var launchClaimed = false

    @Volatile
    private var notice: Notice? = null

    fun gate(enabled: Boolean, connected: Boolean): Gate = when {
        !enabled -> Gate.DISABLED
        !connected -> Gate.NO_ACCESS
        else -> Gate.CAPTURE
    }

    /** Holds the capture for the launch that is about to start; it never reaches disk. */
    fun stage(result: ScreenCaptureResult) {
        staged = result
        launchClaimed = false
    }

    /**
     * Marks the launch [MainActivity][dev.jude.assistant.platform.MainActivity] is starting as the
     * tile handoff, and reads and clears the intent marker at the same time.
     */
    fun claimIntent(source: Intent?): Boolean {
        if (source == null) return false
        val marked = source.action == ACTION_READ_SCREEN ||
            source.getBooleanExtra(EXTRA_SCREEN_TILE, false)
        source.removeExtra(EXTRA_SCREEN_TILE)
        if (source.action == ACTION_READ_SCREEN) source.action = null
        return marked && claimLaunch()
    }

    /** True while a staged capture exists; used by MainActivity after a failed marker check. */
    fun claimLaunch(): Boolean {
        if (staged == null) return false
        launchClaimed = true
        return true
    }

    /**
     * The conversation's single consume point. Without a claimed launch it returns null and leaves
     * the staging untouched, so a later plain launch can still clear it instead of attaching it.
     */
    fun consume(): ScreenCaptureResult? {
        if (!launchClaimed) return null
        val result = staged
        staged = null
        launchClaimed = false
        return result
    }

    /** Drops a stale capture after a plain launch; a rotation keeps an unconsumed one. */
    fun clear() {
        staged = null
        launchClaimed = false
    }

    fun postNotice(reason: Notice) {
        notice = reason
    }

    fun consumeNotice(): Notice? = notice.also { notice = null }

    /** The tile launch: the capture is already staged and the action identifies the handoff. */
    fun intent(context: Context): Intent = ConversationLaunch.intent(context)
        .setAction(ACTION_READ_SCREEN)
        .putExtra(EXTRA_SCREEN_TILE, true)

    fun pendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_CODE_TILE,
        intent(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** A tile tap that cannot capture opens the screen-awareness settings with its reason. */
    fun settingsIntent(context: Context): Intent = ConversationLaunch.intent(context)
        .putExtra(JudeRouteNames.EXTRA_ROUTE, ROUTE_SCREEN_AWARENESS)

    fun settingsPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_CODE_SETTINGS,
        settingsIntent(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
