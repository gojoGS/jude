package dev.jude.assistant.platform

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.jude.assistant.R
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.voice.VoiceEntry

/**
 * Quick Settings tile: one tap enters the voice turn. The launch carries the same [VoiceEntry]
 * intent as the widget and shortcut, so [MainActivity] owns talk-mode
 * setup and listening. minSdk is 35, so the PendingIntent form of
 * [startActivityAndCollapse] (API 34+) is always the one the platform allows.
 */
class JudeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = getString(R.string.app_name)
            icon = Icon.createWithResource(this@JudeTileService, R.drawable.ic_voice_entry)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        EventLog.add("QS tile tap locked=$isLocked")
        val launch = Runnable {
            startActivityAndCollapse(VoiceEntry.pendingIntent(this, VoiceEntry.REQUEST_CODE_TILE))
        }
        // Quick Settings is reachable above the keyguard, but activity starts from it are refused
        // while the device is locked. Ask the platform to run the launch after unlock; the
        // activity's own showWhenLocked path still applies once it is on screen.
        if (isLocked) unlockAndRun(launch) else launch.run()
    }
}
