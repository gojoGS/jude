package dev.jude.assistant.ui.automations

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationEngine
import dev.jude.assistant.automation.AutomationPolicy
import dev.jude.assistant.automation.AutomationScheduler
import dev.jude.assistant.automation.AutomationStore
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.automation.AutomationWatcher
import dev.jude.assistant.automation.GeofenceAlerts
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.platform.CapabilityState
import javax.inject.Inject

/** The system gates and endpoint the screen reads; recomputed whenever the screen resumes. */
internal data class AutomationsCapabilities(
    val notificationsEnabled: Boolean = true,
    val exactAlarmsAllowed: Boolean = true,
    val notificationAccess: Boolean = true,
    val calendarGranted: Boolean = true,
    val fineLocationGranted: Boolean = true,
    val backgroundLocationGranted: Boolean = true,
    val postNotificationsGranted: Boolean = true,
    val backendUrl: String = "",
    val backendConfigured: Boolean = false,
) {
    val geofenceGranted: Boolean get() = fineLocationGranted && backgroundLocationGranted
}

/**
 * The store, engine, and scheduler behind the screen. The ViewModel never touches Android types, so
 * every list, editor, and scheduling decision runs in a JVM test with a fake implementation.
 */
internal interface AutomationsGateway {

    fun load(): List<Automation>

    fun capabilities(): AutomationsCapabilities

    fun nextId(): Long

    fun add(automation: Automation): Boolean

    fun update(automation: Automation)

    /** Arms or cancels exactly what this record's trigger needs, and syncs the watcher. */
    fun applyScheduling(automation: Automation)

    fun setEnabled(id: Long, enabled: Boolean)

    fun delete(id: Long)

    fun runNow(id: Long): String

    /** Re-arms calendar and location rows whose status says the grant was missing. */
    fun armStale(onChanged: () -> Unit)
}

internal class AutomationsGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : AutomationsGateway {

    private val store by lazy { AutomationStore(context) }

    override fun load(): List<Automation> = store.all()

    override fun capabilities(): AutomationsCapabilities {
        val connection = BackendConfig(context).connection
        return AutomationsCapabilities(
            notificationsEnabled = CapabilityState.notificationsEnabled(context),
            exactAlarmsAllowed = CapabilityState.exactAlarmsAllowed(context),
            notificationAccess = CapabilityState.notificationAccess(context),
            calendarGranted = CapabilityState.calendarGranted(context),
            fineLocationGranted = CapabilityState.fineLocationGranted(context),
            backgroundLocationGranted = CapabilityState.backgroundLocationGranted(context),
            postNotificationsGranted = context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED,
            backendUrl = connection.url,
            backendConfigured = connection.isConfigured,
        )
    }

    override fun nextId(): Long = store.nextId()

    override fun add(automation: Automation): Boolean = store.add(automation)

    override fun update(automation: Automation) {
        store.update(automation)
    }

    override fun applyScheduling(automation: Automation) {
        // A row that changed away from a location trigger must not keep its old circle.
        if (automation.trigger !is AutomationTrigger.Geofence) {
            GeofenceAlerts.remove(context, automation.id)
        }
        when {
            !automation.enabled -> {
                AutomationScheduler(context).cancel(automation.id)
                GeofenceAlerts.remove(context, automation.id)
            }
            automation.trigger is AutomationTrigger.Time ->
                AutomationScheduler(context).schedule(automation)
            automation.trigger is AutomationTrigger.CalendarEvent ->
                AutomationEngine(context).armCalendar(automation)
            automation.trigger is AutomationTrigger.Geofence ->
                AutomationEngine(context).registerGeofence(automation)
            else -> AutomationScheduler(context).cancel(automation.id)
        }
        AutomationWatcher.sync(context)
    }

    override fun setEnabled(id: Long, enabled: Boolean) {
        val automation = store.get(id) ?: return
        val updated = automation.copy(
            enabled = enabled,
            consecutiveFailures = if (enabled) 0 else automation.consecutiveFailures,
        )
        store.update(updated)
        applyScheduling(updated)
        EventLog.add(
            "Automation \"${updated.title}\" ${if (enabled) "resumed" else "paused"}",
        )
    }

    override fun delete(id: Long) {
        AutomationScheduler(context).cancel(id)
        GeofenceAlerts.remove(context, id)
        store.remove(id)
        AutomationWatcher.sync(context)
    }

    override fun runNow(id: Long): String = AutomationEngine(context).runManual(id).message

    override fun armStale(onChanged: () -> Unit) {
        if (CapabilityState.calendarGranted(context)) {
            val engine = AutomationEngine(context)
            store.all()
                .filter {
                    it.enabled &&
                        it.trigger is AutomationTrigger.CalendarEvent &&
                        it.lastStatus == AutomationPolicy.STATUS_CALENDAR_OFF
                }
                .forEach { engine.armCalendar(it) { onChanged() } }
        }
        if (CapabilityState.geofenceGranted(context)) {
            val engine = AutomationEngine(context)
            store.all()
                .filter {
                    it.enabled &&
                        it.trigger is AutomationTrigger.Geofence &&
                        it.lastStatus == AutomationPolicy.STATUS_LOCATION_OFF
                }
                .forEach { engine.registerGeofence(it) { onChanged() } }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class AutomationsModule {

    @Binds
    abstract fun automationsGateway(impl: AutomationsGatewayImpl): AutomationsGateway
}
