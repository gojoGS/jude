package dev.jude.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Spike control panel. Not the product UI: everything here exists to answer Phase 0 questions
 * and to show results without needing a debugger.
 */
class MainActivity : JudeActivity() {

    private lateinit var output: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        val title = TextView(this).apply {
            text = "Jude spike controls"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = judeType.title
            setTextColor(judePalette.textPrimary)
        }
        root.addView(title)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        output = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextIsSelectable(true)
            setTextColor(judePalette.textSecondary)
            typeface = judeType.body
            setPadding(0, dp(8), 0, dp(8))
        }
        scroll.addView(output)
        root.addView(scroll)

        root.addView(button("Refresh state") { renderState() })
        root.addView(button("Request mic + notification permission") { requestPermissionsCompat() })
        root.addView(button("Start mic probe (foreground service)") { startMicProbe() })
        root.addView(button("Stop mic probe") {
            stopService(Intent(this, MicProbeService::class.java))
            EventLog.add("Main.stop mic probe requested")
        })
        root.addView(button("Open assistant settings") {
            runCatching {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            }.onFailure { EventLog.add("cannot open voice input settings: ${it.message}") }
        })
        root.addView(button("Show registered assistant services") { listAssistantServices() })
        root.addView(button("Fire ACTION_ASSIST intent") { fireAssist() })
        root.addView(button("Where is the adb 'set default' command?") { showDefaultCommand() })

        setContentView(root)

        EventLog.onChange = {
            output.post { renderLog() }
        }
        renderState()
        EventLog.add("Main.onCreate")
    }

    override fun onDestroy() {
        EventLog.onChange = null
        super.onDestroy()
    }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { action() }
        }

    private fun renderState() {
        val assistant = readSetting("voice_interaction_service")
        val assistantLegacy = readSetting("assistant")
        val isDefault = assistant?.contains(packageName) == true
        EventLog.add("STATE default_assistant=${if (isDefault) "JUDE" else assistant}")
        EventLog.add("STATE assistant_legacy=$assistantLegacy")
        EventLog.add("STATE record_audio_granted=${checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED}")
        EventLog.add("STATE sdk=${android.os.Build.VERSION.SDK_INT} device=${android.os.Build.MODEL}")
        renderLog()
    }

    private fun readSetting(key: String): String? = try {
        Settings.Secure.getString(contentResolver, key)
    } catch (e: Exception) {
        "unreadable: ${e.javaClass.simpleName}"
    }

    private fun renderLog() {
        output.text = EventLog.snapshot().joinToString("\n")
        output.setTextColor(judePalette.textSecondary)
    }

    private fun requestPermissionsCompat() {
        val missing = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isEmpty()) {
            EventLog.add("permissions already granted")
            return
        }
        requestPermissions(missing.toTypedArray(), 42)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        permissions.forEachIndexed { index, permission ->
            EventLog.add("perm ${permission.substringAfterLast('.')}=${grantResults.getOrNull(index) == PackageManager.PERMISSION_GRANTED}")
        }
    }

    private fun startMicProbe() {
        try {
            val intent = Intent(this, MicProbeService::class.java)
                .putExtra(MicProbeService.EXTRA_DURATION_MS, 60_000L)
            startForegroundService(intent)
            EventLog.add("Main.startForegroundService dispatched (60s probe)")
        } catch (e: Exception) {
            // Background FGS start restrictions surface here on Android 12+.
            EventLog.add("Main.startForegroundService BLOCKED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun listAssistantServices() {
        val intent = Intent("android.service.voice.VoiceInteractionService")
        val services = packageManager.queryIntentServices(intent, PackageManager.MATCH_ALL)
        EventLog.add("registered assistant services: ${services.size}")
        services.forEach { info ->
            val name = "${info.serviceInfo.packageName}/${info.serviceInfo.name}"
            val preferred = if (info.serviceInfo.packageName == packageName) "  <== jude" else ""
            EventLog.add("  $name$preferred")
        }
    }

    private fun fireAssist() {
        runCatching {
            startActivity(Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            EventLog.add("ACTION_ASSIST fired")
        }.onFailure { EventLog.add("ACTION_ASSIST failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun showDefaultCommand() {
        EventLog.add("adb command to test default assistant role:")
        EventLog.add("  adb shell settings put secure voice_interaction_service dev.jude.assistant/.JudeVoiceInteractionService")
        EventLog.add("  adb shell settings put secure assistant dev.jude.assistant/.JudeVoiceInteractionService")
        EventLog.add("  adb shell settings put secure enabled_accessibility_services dev.jude.assistant/.JudeVoiceInteractionService")
        EventLog.add("restore:")
        EventLog.add("  adb shell settings put secure voice_interaction_service com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService")
        EventLog.add("  adb shell settings put secure assistant com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}


