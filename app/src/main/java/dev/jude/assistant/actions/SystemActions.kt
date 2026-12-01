package dev.jude.assistant.actions

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.devices.DeviceBridgeService
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.reminders.ReminderStore
import dev.jude.contracts.ControlTorchArgs
import dev.jude.contracts.DeviceStatusResult
import dev.jude.contracts.DndResult
import dev.jude.contracts.NetworkInfo
import dev.jude.contracts.SetDndArgs
import dev.jude.contracts.SetVolumeArgs
import dev.jude.contracts.TorchResult
import dev.jude.contracts.VolumeLevels
import dev.jude.contracts.VolumeResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt


/** Device state and the system switches Jude is allowed to flip: flashlight, volume, DND. */
class SystemActions(context: Context) {

    private val context = context.applicationContext
    private val reminders = ReminderStore(this.context)

    fun controlTorch(args: ControlTorchArgs): ActionResult {
        val on = args.on
        val manager = context.getSystemService(CameraManager::class.java)
            ?: return ActionResult(false, "Camera service is not available.")
        val cameraId = manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ActionResult(false, "This phone reports no flashlight.")

        manager.setTorchMode(cameraId, on)
        return ActionResult(
            true,
            if (on) "Flashlight on." else "Flashlight off.",
            TorchResult(on = on),
        )
    }

    fun setVolume(args: SetVolumeArgs): ActionResult {
        val name = args.stream.lowercase(Locale.US)
        val stream = when (name) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> return ActionResult(false, "Stream must be media, ring, alarm, or notification.")
        }
        val percent = args.percent
        if (percent !in 0..100) return ActionResult(false, "Volume percent must be between 0 and 100.")

        val audio = context.getSystemService(AudioManager::class.java)
            ?: return ActionResult(false, "Audio service is not available.")
        val max = audio.getStreamMaxVolume(stream)
        val target = (max * percent / 100f).roundToInt()
        audio.setStreamVolume(stream, target, 0)
        val actual = audio.getStreamVolume(stream)
        val actualPercent = if (max > 0) (actual * 100f / max).roundToInt() else 0
        val verified = actual == target
        return ActionResult(
            true,
            if (verified) {
                "${name.replaceFirstChar { it.uppercase() }} volume set to $actualPercent percent."
            } else {
                "Asked for $percent percent, but $name volume is now $actualPercent percent."
            },
            VolumeResult(
                stream = name,
                requestedPercent = percent,
                actualPercent = actualPercent,
                verified = verified,
            ),
        )
    }

    fun setDnd(args: SetDndArgs): ActionResult {
        val mode = args.mode.lowercase(Locale.US)
        val filter = when (mode) {
            "off" -> NotificationManager.INTERRUPTION_FILTER_ALL
            "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            "none" -> NotificationManager.INTERRUPTION_FILTER_NONE
            else -> return ActionResult(false, "DND mode must be off, priority, alarms, or none.")
        }
        if (!CapabilityState.dndAccess(context)) {
            return ActionResult(
                false,
                "Do Not Disturb access is not granted. Open Jude settings, Actions, Access, and grant DND access.",
            )
        }
        val manager = CapabilityState.dndManager(context)
            ?: return ActionResult(false, "Notification service is not available.")
        if (manager.currentInterruptionFilter == filter) {
            val current = dndMode(manager.currentInterruptionFilter)
            return ActionResult(
                true,
                "Do Not Disturb is already ${describeDnd(current)}.",
                DndResult(requested = mode, actual = current, verified = true),
            )
        }
        manager.setInterruptionFilter(filter)
        val actual = dndMode(manager.currentInterruptionFilter)
        return ActionResult(
            true,
            "Do Not Disturb is now ${describeDnd(actual)}.",
            DndResult(requested = mode, actual = actual, verified = actual == mode),
        )
    }

    fun deviceStatus(): ActionResult {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val timezone = TimeZone.getDefault().id
        val (batteryPercent, chargingNow) = batteryState()
        val network = networkInfo()
        val (volumes, ringerMode) = audioState()
        val (dndAccess, dnd) = dndState()
        val power = context.getSystemService(PowerManager::class.java)
        val data = DeviceStatusResult(
            time = time,
            timezone = timezone,
            batteryPercent = batteryPercent,
            charging = chargingNow,
            network = network,
            volumes = volumes,
            ringerMode = ringerMode,
            dndAccess = dndAccess,
            dnd = dnd,
            notificationAccess = CapabilityState.notificationAccess(context),
            contactsAccess = CapabilityState.contactsGranted(context),
            callAccess = CapabilityState.callGranted(context),
            screenOn = power?.isInteractive ?: true,
            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            locale = Locale.getDefault().toLanguageTag(),
            actionsEnabled = ActionSettings.actionsEnabled(context),
            backgroundBridge = DeviceBridgeService.state.value.running,
            reminders = reminders.all().size,
        )

        val batteryText = batteryPercent
            ?.let { if (it >= 0) "$it% battery" else "battery unknown" }
            ?: "battery unknown"
        val charging = if (chargingNow == true) " (charging)" else ""
        val transport = network?.transport ?: "offline"
        val media = volumes?.media ?: -1
        return ActionResult(
            true,
            "It is $time, $batteryText$charging, $transport, media volume $media%.",
            data,
        )
    }

    private fun batteryState(): Pair<Int?, Boolean?> {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null to null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val percent = if (level >= 0 && scale > 0) (level * 100f / scale).roundToInt() else -1
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return percent to charging
    }

    private fun networkInfo(): NetworkInfo? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val caps = manager.getNetworkCapabilities(manager.activeNetwork)
        val transport = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        return NetworkInfo(
            transport = transport,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false,
        )
    }

    private fun audioState(): Pair<VolumeLevels?, String?> {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null to null
        val levels = listOf(
            "media" to AudioManager.STREAM_MUSIC,
            "ring" to AudioManager.STREAM_RING,
            "alarm" to AudioManager.STREAM_ALARM,
            "notification" to AudioManager.STREAM_NOTIFICATION,
        ).associate { (name, stream) ->
            val max = audio.getStreamMaxVolume(stream)
            val current = audio.getStreamVolume(stream)
            name to if (max > 0) (current * 100f / max).roundToInt() else 0
        }
        val volumes = VolumeLevels(
            media = levels.getValue("media"),
            ring = levels.getValue("ring"),
            alarm = levels.getValue("alarm"),
            notification = levels.getValue("notification"),
        )
        val ringer = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        return volumes to ringer
    }

    private fun dndState(): Pair<Boolean?, String?> {
        val notifications = context.getSystemService(NotificationManager::class.java)
            ?: return null to null
        val access = notifications.isNotificationPolicyAccessGranted
        return access to if (access) dndMode(notifications.currentInterruptionFilter) else null
    }


    private fun dndMode(filter: Int): String = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
        else -> "unknown"
    }

    private fun describeDnd(mode: String): String = when (mode) {
        "off" -> "off"
        "priority" -> "priority only"
        "alarms" -> "alarms only"
        "none" -> "total silence"
        else -> mode
    }
}
