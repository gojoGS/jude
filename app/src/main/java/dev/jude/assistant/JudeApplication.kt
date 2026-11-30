package dev.jude.assistant

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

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
    }
}
