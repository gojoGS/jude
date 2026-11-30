package dev.jude.assistant.ui.diagnostics

import android.content.Context
import android.os.Build
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.R
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.McpCatalogRow
import dev.jude.assistant.backend.McpServersApi
import dev.jude.assistant.diagnostics.DiagnosticEvent
import dev.jude.assistant.diagnostics.DiagnosticLine
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.HealthProbe
import dev.jude.assistant.diagnostics.SelfTestState
import dev.jude.assistant.diagnostics.SelfTestStore
import dev.jude.assistant.diagnostics.autostartGuide
import dev.jude.assistant.diagnostics.selfTestDeliveredAt
import dev.jude.assistant.diagnostics.selfTestState
import dev.jude.assistant.platform.CapabilityState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal interface DiagnosticsGateway {

    suspend fun snapshot(): DiagnosticsSnapshot

    suspend fun health(): Result<HealthProbe>

    suspend fun settings(): Result<AssistantSettings>

    suspend fun mcpCatalog(): Result<McpCatalogRow>
}

internal class DiagnosticsGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DiagnosticsGateway {

    override suspend fun snapshot(): DiagnosticsSnapshot = withContext(Dispatchers.IO) {
        val config = BackendConfig(context)
        val pairing = config.pairing
        val connection = config.connection
        val notPaired = context.getString(R.string.diagnostics_not_paired)
        DiagnosticsSnapshot(
            serverName = pairing?.serverName,
            backendUrl = connection.url.ifBlank { notPaired },
            device = pairing?.let { state ->
                listOfNotNull(
                    state.deviceName.ifBlank { context.getString(R.string.diagnostics_this_phone) },
                    state.deviceId.takeIf { it.isNotBlank() && it != "legacy" },
                ).joinToString(context.getString(R.string.diagnostics_dot_separator))
            },
            capabilities = capabilityLines(),
            reliability = reliabilityLines(),
            selfTest = selfTestDisplay(),
            events = EventLog.recent(context, 20).map { DiagnosticEvent(it.at, it.message) },
            toolsEnabled = PhoneAction.entries.count { ActionSettings.isToolEnabled(context, it.id) },
            toolsTotal = PhoneAction.entries.size,
        )
    }

    override suspend fun health(): Result<HealthProbe> = suspendCancellableCoroutine { continuation ->
        JudeBackend(BackendConfig(context).connection).health { result ->
            if (continuation.isActive) continuation.resume(result)
        }
    }

    override suspend fun settings(): Result<AssistantSettings> =
        suspendCancellableCoroutine { continuation ->
            JudeBackend(BackendConfig(context).connection).assistantSettings { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }

    override suspend fun mcpCatalog(): Result<McpCatalogRow> {
        val connection = BackendConfig(context).pairing?.connection()
            ?: return Result.failure(
                IllegalStateException(context.getString(R.string.diagnostics_not_paired)),
            )
        return suspendCancellableCoroutine { continuation ->
            McpServersApi.catalog(connection) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
    }

    private fun capabilityLines(): List<DiagnosticLine> = listOf(
        DiagnosticLine(
            context.getString(R.string.diagnostics_notification_access),
            grantedText(CapabilityState.notificationAccess(context)),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_dnd_access),
            grantedText(CapabilityState.dndAccess(context)),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_exact_alarms),
            grantedText(CapabilityState.exactAlarmsAllowed(context)),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_battery_optimization),
            context.getString(
                if (CapabilityState.batteryOptimizationIgnored(context)) {
                    R.string.diagnostics_battery_exempt
                } else {
                    R.string.diagnostics_battery_optimized
                },
            ),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_full_screen_intent),
            grantedText(CapabilityState.fullScreenIntentAccess(context)),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_contacts_call),
            grantedText(
                CapabilityState.contactsGranted(context) && CapabilityState.callGranted(context),
            ),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_location),
            grantedText(CapabilityState.locationGranted(context)),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_calendar),
            grantedText(CapabilityState.calendarGranted(context)),
        ),
        DiagnosticLine(
            context.getString(R.string.diagnostics_sms),
            grantedText(CapabilityState.smsGranted(context)),
        ),
    )

    private fun reliabilityLines(): List<DiagnosticLine> {
        val guide = autostartGuide(Build.MANUFACTURER.orEmpty())
        return listOf(
            DiagnosticLine(
                context.getString(R.string.reliability_battery_title),
                context.getString(
                    if (CapabilityState.batteryOptimizationIgnored(context)) {
                        R.string.diagnostics_battery_exempt
                    } else {
                        R.string.diagnostics_battery_optimized
                    },
                ),
            ),
            DiagnosticLine(
                context.getString(R.string.reliability_autostart_title),
                context.getString(R.string.diagnostics_state_manual) +
                    context.getString(R.string.diagnostics_dot_separator) + guide.label,
            ),
            DiagnosticLine(
                context.getString(R.string.reliability_notifications_title),
                grantedText(CapabilityState.notificationsEnabled(context)),
            ),
            DiagnosticLine(
                context.getString(R.string.reliability_exact_alarms_title),
                grantedText(CapabilityState.exactAlarmsAllowed(context)),
            ),
        )
    }

    private fun selfTestDisplay(): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val record = SelfTestStore(context).load()
        val deliveredAt = selfTestDeliveredAt(record, EventLog.recent(context, 100))
        return when (selfTestState(record, deliveredAt, System.currentTimeMillis())) {
            SelfTestState.NONE -> context.getString(R.string.reliability_self_test_none)
            SelfTestState.WAITING -> context.getString(R.string.reliability_self_test_waiting)
            SelfTestState.DELIVERED -> context.getString(
                R.string.reliability_self_test_delivered,
                time.format(Date(deliveredAt ?: 0L)),
            )
            SelfTestState.MISSED -> context.getString(
                R.string.reliability_self_test_missed,
                time.format(Date(record?.scheduledAt ?: 0L)),
            )
        }
    }

    private fun grantedText(granted: Boolean): String = context.getString(
        if (granted) R.string.diagnostics_state_granted else R.string.diagnostics_state_missing,
    )
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DiagnosticsModule {

    @Binds
    abstract fun diagnosticsGateway(impl: DiagnosticsGatewayImpl): DiagnosticsGateway
}
