package dev.jude.assistant.platform

import android.app.Activity
import android.app.Application
import android.os.Bundle
import dagger.hilt.android.HiltAndroidApp
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.conversation.OutboxNetwork
import dev.jude.assistant.conversation.OutboxScheduler
import dev.jude.assistant.conversation.OutboxWorker
import dev.jude.assistant.devices.DeviceBridgePolicy
import dev.jude.assistant.devices.DeviceBridgeService
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.reminders.ReminderSync
import dev.jude.assistant.ui.car.CarModeSettings

/**
 * Installs the application context for [EventLog]. Background receivers and services log events
 * but have no Activity context to hand, so the persisted event ring is wired once here.
 *
 * It also starts the offline outbox: a process start is one of the retry points, and the
 * connectivity callback only exists while this process does.
 *
 * The activity callbacks put the action bridge back on every visible screen. A foreground start
 * is the one Android always allows, so an update, a force-stop, or an OEM cleaner cannot leave the
 * bridge down until the user finds the Action permissions switch.
 */
@HiltAndroidApp
class JudeApplication : Application() {

    /** Activities between onStart and onStop; zero means nothing of Jude is visible. */
    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        EventLog.install(this)
        OutboxNetwork.install(this)
        OutboxScheduler(this).armNext()
        OutboxWorker.attemptNow(this, "app start")
        // A reinstall starts with an empty local store; restore the backend copy before the user
        // opens the Knowledge tab.
        ReminderSync.sync(this)
        // A killed car mode could leave spoken replies borrowed; a process start is never live car mode.
        CarModeSettings(this).releaseStaleBorrow()
        registerActivityLifecycleCallbacks(BridgeLifecycle())
    }

    private inner class BridgeLifecycle : Application.ActivityLifecycleCallbacks {

        override fun onActivityStarted(activity: Activity) {
            startedActivities++
        }

        override fun onActivityResumed(activity: Activity) {
            if (DeviceBridgePolicy.canRun(activity)) DeviceBridgeService.start(activity)
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities = (startedActivities - 1).coerceAtLeast(0)
            if (startedActivities > 0 || activity.isChangingConfigurations) return
            // The bridge exists to answer the backend; with the background switch off it only
            // lives while a screen does. The last stop is the app leaving the foreground.
            if (!ActionSettings.backgroundEnabled(activity)) DeviceBridgeService.stop(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
