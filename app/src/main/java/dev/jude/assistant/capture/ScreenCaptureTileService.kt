package dev.jude.assistant.capture

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.jude.assistant.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/**
 * Quick Settings tile: read the app in front, then open Jude with the text attached.
 *
 * The capture must happen before Jude is in front, so it runs here, while Quick Settings is the
 * only thing above the third-party app. The accessibility traversal moves to IO like the
 * conversation's Read screen action; the launch then uses [startActivityAndCollapse], which is the
 * only activity start a tile may make from the background. minSdk is 35, so the PendingIntent
 * overload (API 34+) is the one the platform allows.
 *
 * A disabled feature or a disconnected accessibility service never captures: the tap opens the
 * screen-awareness settings and leaves a notice explaining why. There is no listening state and
 * no background loop, so no tile visibility or listening request is needed.
 */
class ScreenCaptureTileService : TileService() {

    /**
     * The tile is unbound when Quick Settings closes, but the capture-and-launch pass must outlive
     * that unbind. The scope is intentionally not cancelled in [onDestroy]; the pass ends itself.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        when (ScreenTileHandoff.gate(ScreenSettings.enabled(this), ScreenReaderService.connected())) {
            ScreenTileHandoff.Gate.DISABLED -> openSettings(ScreenTileHandoff.Notice.DISABLED)
            ScreenTileHandoff.Gate.NO_ACCESS -> openSettings(ScreenTileHandoff.Notice.NO_ACCESS)
            ScreenTileHandoff.Gate.CAPTURE -> {
                if (isLocked) unlockAndRun { captureAndLaunch() } else captureAndLaunch()
            }
        }
        updateTile()
    }

    private fun captureAndLaunch() {
        scope.launch {
            val result = withContext(Dispatchers.IO) { ScreenReaderService.captureTile() }
            ScreenTileHandoff.stage(result)
            startActivityAndCollapse(ScreenTileHandoff.pendingIntent(this@ScreenCaptureTileService))
        }
    }

    private fun openSettings(reason: ScreenTileHandoff.Notice) {
        ScreenTileHandoff.postNotice(reason)
        startActivityAndCollapse(ScreenTileHandoff.settingsPendingIntent(this))
    }

    private fun updateTile() {
        val ready = ScreenSettings.enabled(this) && ScreenReaderService.connected()
        qsTile?.apply {
            label = getString(R.string.screen_tile_label)
            icon = Icon.createWithResource(this@ScreenCaptureTileService, R.drawable.ic_screen_tile)
            state = if (ready) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
