package dev.jude.assistant

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionService

/**
 * Spike target A: prove a third-party app can own the digital-assistant role.
 * Every lifecycle callback is logged so `dumpsys`/logcat shows what the framework grants.
 */
class JudeVoiceInteractionService : VoiceInteractionService() {

    override fun onCreate() {
        super.onCreate()
        EventLog.add("VIS.onCreate pkg=$packageName")
    }

    override fun onReady() {
        super.onReady()
        EventLog.add("VIS.onReady")
        val hint = ComponentName(this, JudeSessionService::class.java)
        EventLog.add("VIS.sessionComponent=$hint")
    }

    override fun onShutdown() {
        EventLog.add("VIS.onShutdown")
        super.onShutdown()
    }

    override fun onBind(intent: android.content.Intent): android.os.IBinder? {
        EventLog.add("VIS.onBind action=${intent.action}")
        return super.onBind(intent)
    }

    override fun onLaunchVoiceAssistFromKeyguard() {
        EventLog.add("VIS.onLaunchVoiceAssistFromKeyguard")
        super.onLaunchVoiceAssistFromKeyguard()
    }

    override fun onGetSupportedVoiceActions(voiceActions: MutableSet<String>): MutableSet<String> {
        val result = super.onGetSupportedVoiceActions(voiceActions)
        EventLog.add("VIS.onGetSupportedVoiceActions result=$result")
        return result
    }

    /**
     * True if this service was started as the user's default assistant and can receive the
     * always-on/hotword lifecycle. Useful during the spike; not used in production paths.
     */
    fun isDefaultAssistant(context: Context): Boolean {
        val current = try {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                "voice_interaction_service",
            )
        } catch (e: Exception) {
            null
        }
        return current?.contains(context.packageName) == true
    }

    companion object {
        @Suppress("unused")
        fun debugState(context: Context): Bundle = Bundle().apply {
            putString("pkg", context.packageName)
        }
    }
}
