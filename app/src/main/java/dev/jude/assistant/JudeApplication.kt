package dev.jude.assistant

import android.app.Application

/**
 * Installs the application context for [EventLog]. Background receivers and services log events
 * but have no Activity context to hand, so the persisted event ring is wired once here.
 */
class JudeApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        EventLog.install(this)
    }
}
