package dev.jude.assistant.voice

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import dev.jude.assistant.diagnostics.EventLog

class JudeSessionService : VoiceInteractionSessionService() {

    override fun onCreate() {
        super.onCreate()
        EventLog.add("VISS.onCreate")
    }

    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        EventLog.add("VISS.onNewSession args=${args?.keySet()?.joinToString() ?: "null"}")
        return JudeSession(this)
    }

    override fun onBind(intent: android.content.Intent): android.os.IBinder? {
        EventLog.add("VISS.onBind action=${intent.action}")
        return super.onBind(intent)
    }
}
