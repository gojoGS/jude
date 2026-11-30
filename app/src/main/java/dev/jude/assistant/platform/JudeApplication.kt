package dev.jude.assistant.platform

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.jude.assistant.conversation.OutboxNetwork
import dev.jude.assistant.conversation.OutboxScheduler
import dev.jude.assistant.conversation.OutboxWorker
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.ui.car.CarModeSettings

/**
 * Installs the application context for [EventLog]. Background receivers and services log events
 * but have no Activity context to hand, so the persisted event ring is wired once here.
 *
 * It also starts the offline outbox: a process start is one of the retry points, and the
 * connectivity callback only exists while this process does.
 */
@HiltAndroidApp
class JudeApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        EventLog.install(this)
        OutboxNetwork.install(this)
        OutboxScheduler(this).armNext()
        OutboxWorker.attemptNow(this, "app start")
        // A killed car mode could leave spoken replies borrowed; a process start is never live car mode.
        CarModeSettings(this).releaseStaleBorrow()
    }
}
