package dev.jude.assistant.ui.settings

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.R
import dev.jude.assistant.actions.ActionCopy
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.backend.PairingApi
import dev.jude.assistant.backend.SpotifyAuth
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.capture.ScreenReaderService
import dev.jude.assistant.capture.ScreenSettings
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.SelfTestRecord
import dev.jude.assistant.diagnostics.SelfTestState
import dev.jude.assistant.diagnostics.SelfTestStore
import dev.jude.assistant.diagnostics.selfTestDeliveredAt
import dev.jude.assistant.diagnostics.selfTestState
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderScheduler
import dev.jude.assistant.reminders.ReminderStore
import dev.jude.assistant.voice.SonioxTtsEngine
import dev.jude.assistant.voice.VoiceProfile
import javax.inject.Inject

/** Runtime grant state for the action-permissions screen. */
data class AccessState(
    val notifications: Boolean = false,
    val dnd: Boolean = false,
    val fullScreenAlarms: Boolean = false,
    val contacts: Boolean = false,
    val calls: Boolean = false,
    val location: Boolean = false,
    val preciseLocation: Boolean = false,
    val calendarRead: Boolean = false,
    val calendarWrite: Boolean = false,
    val sms: Boolean = false,
)

data class ToolAccess(
    val id: String,
    val label: String,
    val description: String,
    val enabled: Boolean,
)

/**
 * Tool switches and blocked packages still live only in [ActionSettings]; the repository exposes
 * just the two master switches. This feature-local seam keeps the screen off SharedPreferences.
 */
interface ActionPermissionStore {
    fun access(): AccessState
    fun tools(): List<ToolAccess>
    fun blockedCount(): Int
    fun blockedPackages(): Set<String>
    fun setToolEnabled(id: String, enabled: Boolean)
    fun setBlockedPackages(packages: Set<String>)

    /** The notification's Stop, which the bridge policy obeys until an explicit start. */
    fun bridgeStopped(): Boolean
    fun setBridgeStopped(stopped: Boolean)
}

class ActionPermissionData @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActionPermissionStore {

    override fun access(): AccessState = AccessState(
        notifications = CapabilityState.notificationAccess(context),
        dnd = CapabilityState.dndAccess(context),
        fullScreenAlarms = CapabilityState.fullScreenIntentAccess(context),
        contacts = CapabilityState.contactsGranted(context),
        calls = CapabilityState.callGranted(context),
        location = CapabilityState.locationGranted(context),
        preciseLocation = CapabilityState.fineLocationGranted(context),
        calendarRead = CapabilityState.calendarGranted(context),
        calendarWrite = CapabilityState.calendarWriteGranted(context),
        sms = CapabilityState.smsGranted(context),
    )

    override fun tools(): List<ToolAccess> = PhoneAction.entries.map { action ->
        ToolAccess(
            id = action.id,
            label = action.settingsLabel,
            description = action.description,
            enabled = ActionSettings.isToolEnabled(context, action.id),
        )
    }

    override fun blockedCount(): Int = ActionSettings.blockedPackages(context).size

    override fun blockedPackages(): Set<String> = ActionSettings.blockedPackages(context)

    override fun setToolEnabled(id: String, enabled: Boolean) {
        ActionSettings.setToolEnabled(context, id, enabled)
    }

    override fun setBlockedPackages(packages: Set<String>) {
        ActionSettings.setBlockedPackages(context, packages)
    }

    override fun bridgeStopped(): Boolean = ActionSettings.bridgeStopped(context)

    override fun setBridgeStopped(stopped: Boolean) {
        ActionSettings.setBridgeStopped(context, stopped)
    }
}

/**
 * Screen awareness has its own opt-in and opt-out stores in [ScreenSettings]. The repository does
 * not expose them, so this seam keeps the screen off SharedPreferences and system APIs.
 */
interface ScreenAwarenessStore {
    fun enabled(): Boolean
    fun askEveryTime(): Boolean
    fun accessibilityGranted(): Boolean
    fun serviceConnected(): Boolean
    fun blockedPackages(): Set<String>
    fun setEnabled(enabled: Boolean)
    fun setAskEveryTime(ask: Boolean)
    fun setBlockedPackages(packages: Set<String>)
}

class ScreenAwarenessData @Inject constructor(
    @ApplicationContext private val context: Context,
) : ScreenAwarenessStore {

    override fun enabled(): Boolean = ScreenSettings.enabled(context)

    override fun askEveryTime(): Boolean = ScreenSettings.askEveryTime(context)

    override fun accessibilityGranted(): Boolean = CapabilityState.accessibilityGranted(context)

    override fun serviceConnected(): Boolean = ScreenReaderService.connected()

    override fun blockedPackages(): Set<String> = ScreenSettings.blockedPackages(context)

    override fun setEnabled(enabled: Boolean) {
        ScreenSettings.setEnabled(context, enabled)
    }

    override fun setAskEveryTime(ask: Boolean) {
        ScreenSettings.setAskEveryTime(context, ask)
    }

    override fun setBlockedPackages(packages: Set<String>) {
        ScreenSettings.setBlockedPackages(context, packages)
    }
}

/** Spotify is not a [SettingsRepository] value; the encrypted session has its own store. */
class SpotifyIntegration @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun configured(): Boolean = SpotifyAuth.configured()

    fun connected(): Boolean = SpotifyAuth.isConnected(context)

    fun disconnect() = SpotifyAuth.disconnect(context)
}

/**
 * Soniox preview playback, kept out of the ViewModel state. Errors arrive on the engine's thread and
 * are surfaced through the callback the ViewModel puts into its state.
 */
class SonioxVoicePreview @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: SettingsRepository,
) : VoicePreview {

    private var engine: SonioxTtsEngine? = null

    override fun play(language: String, voice: String, speed: Float, onError: (String) -> Unit) {
        val player = engine ?: SonioxTtsEngine().also { engine = it }
        player.stop()
        val text = context.getString(
            if (language == "hu") {
                R.string.voice_preview_text_hungarian
            } else {
                R.string.voice_preview_text_english
            },
        )
        TokenProvider(repository.connection()).fetch("tts") { result ->
            result.onSuccess { key ->
                player.speak(
                    text,
                    language,
                    voice,
                    VoiceProfile.clampSpeed(speed),
                    key,
                    object : SonioxTtsEngine.Listener {
                        override fun onSpeakingStarted() = Unit

                        override fun onFinished() = Unit

                        override fun onError(message: String) = onError(message)
                    },
                )
            }.onFailure { error ->
                onError(error.message ?: error.javaClass.simpleName)
            }
        }
    }

    override fun stop() {
        engine?.stop()
        engine = null
    }
}

enum class ReliabilitySelfTest { NONE, WAITING, DELIVERED, MISSED }

data class SelfTestInfo(
    val status: ReliabilitySelfTest,
    val scheduledAt: Long?,
    val deliveredAt: Long?,
)

data class ReliabilitySnapshot(
    val batteryIgnored: Boolean,
    val notificationsEnabled: Boolean,
    val exactAlarmsAllowed: Boolean,
    val manufacturer: String,
    val readyCount: Int,
    val selfTest: SelfTestInfo,
)

/** Background checks, the manual autostart guide, and the self-test reminder path. */
class ReliabilityData @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun snapshot(): ReliabilitySnapshot {
        val record = SelfTestStore(context).load()
        val deliveredAt = selfTestDeliveredAt(record, EventLog.recent(context, 100))
        val state = selfTestState(record, deliveredAt, System.currentTimeMillis())
        val battery = CapabilityState.batteryOptimizationIgnored(context)
        val notifications = CapabilityState.notificationsEnabled(context)
        val exact = CapabilityState.exactAlarmsAllowed(context)
        val ready = listOf(battery, false, notifications, exact).count { it }
        return ReliabilitySnapshot(
            batteryIgnored = battery,
            notificationsEnabled = notifications,
            exactAlarmsAllowed = exact,
            manufacturer = android.os.Build.MANUFACTURER.orEmpty(),
            readyCount = ready,
            selfTest = SelfTestInfo(
                status = state.toUi(),
                scheduledAt = record?.scheduledAt,
                deliveredAt = deliveredAt,
            ),
        )
    }

    /** False when Android refused the exact alarm; the caller reports it. */
    fun scheduleSelfTest(): Boolean {
        val reminders = ReminderStore(context)
        val store = SelfTestStore(context)
        store.load()?.let { previous ->
            ReminderScheduler(context).cancel(previous.reminderId)
            reminders.remove(previous.reminderId)
        }
        val triggerAt = System.currentTimeMillis() + 60_000L
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = "timer",
            triggerAt = triggerAt,
            label = context.getString(R.string.reliability_self_test_reminder_label),
        )
        reminders.add(reminder)
        val scheduled = ReminderScheduler(context).schedule(reminder)
        if (!scheduled.scheduled) {
            reminders.remove(reminder.id)
            return false
        }
        store.save(SelfTestRecord(reminderId = reminder.id, scheduledAt = triggerAt))
        EventLog.add("Self-test reminder scheduled: id=${reminder.id} exact=${scheduled.exact}")
        return true
    }

    private fun SelfTestState.toUi(): ReliabilitySelfTest = when (this) {
        SelfTestState.NONE -> ReliabilitySelfTest.NONE
        SelfTestState.WAITING -> ReliabilitySelfTest.WAITING
        SelfTestState.DELIVERED -> ReliabilitySelfTest.DELIVERED
        SelfTestState.MISSED -> ReliabilitySelfTest.MISSED
    }
}

data class HistoryItem(
    val label: String,
    val at: Long,
    val ok: Boolean,
    val summary: String,
)

/** Action history is the event log's ring buffer, not a settings value. */
class ActionHistoryData @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun entries(): List<HistoryItem> = EventLog.actionHistory(context).map { entry ->
        HistoryItem(
            label = ActionCopy.label(entry.tool),
            at = entry.at,
            ok = entry.ok,
            summary = entry.summary,
        )
    }

    fun clear() = EventLog.clearActions(context)
}

/** The preview engine needs the connection to mint a key; kept as a seam for tests. */
interface VoicePreview {
    fun play(language: String, voice: String, speed: Float, onError: (String) -> Unit)
    fun stop()
}

/** A tiny network seam for the manual endpoint's Test action. */
interface BackendProber {
    fun probe(url: String, token: String, callback: (Boolean) -> Unit)
}

class HttpBackendProber @Inject constructor() : BackendProber {
    override fun probe(url: String, token: String, callback: (Boolean) -> Unit) {
        BackendConfig.probe(url, token, callback)
    }
}

/** The pairing API behind an interface so the ViewModel tests never touch the network. */
interface ConnectionApi {
    fun pair(
        host: String,
        code: String,
        deviceName: String,
        callback: (Result<BackendPairingState>) -> Unit,
    )

    fun test(
        connection: BackendConnection,
        callback: (Result<Unit>) -> Unit,
    )

    fun rotate(
        state: BackendPairingState,
        callback: (Result<BackendPairingState>) -> Unit,
    )

    fun fetchFingerprint(baseUrl: String, callback: (Result<String>) -> Unit)
}

class LiveConnectionApi @Inject constructor() : ConnectionApi {
    override fun pair(
        host: String,
        code: String,
        deviceName: String,
        callback: (Result<BackendPairingState>) -> Unit,
    ) = PairingApi.pair(host, code, deviceName, callback)

    override fun test(
        connection: BackendConnection,
        callback: (Result<Unit>) -> Unit,
    ) = PairingApi.test(connection, callback)

    override fun rotate(
        state: BackendPairingState,
        callback: (Result<BackendPairingState>) -> Unit,
    ) = PairingApi.rotate(state, callback)

    override fun fetchFingerprint(baseUrl: String, callback: (Result<String>) -> Unit) =
        PairingApi.fetchFingerprint(baseUrl, callback)
}
