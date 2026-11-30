package dev.jude.assistant.voice

import android.content.Intent
import android.os.IBinder
import android.service.voice.VoiceInteractionService
import dev.jude.assistant.diagnostics.EventLog


/**
 * Owns the digital-assistant role. The system binds this service for the assistant gesture and
 * hands each interaction to [JudeSessionService], which forwards into the conversation screen.
 */
class JudeVoiceInteractionService : VoiceInteractionService() {

    override fun onCreate() {
        super.onCreate()
        EventLog.add("VIS.onCreate pkg=$packageName")
    }

    override fun onReady() {
        super.onReady()
        EventLog.add("VIS.onReady")
    }

    override fun onShutdown() {
        EventLog.add("VIS.onShutdown")
        super.onShutdown()
    }

    override fun onBind(intent: Intent): IBinder? {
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
}
