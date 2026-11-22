package dev.jude.assistant

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Placeholder implementation only. Exists because VoiceInteractionService marks itself invalid
 * without a `recognitionService` attribute. Real transcription (sherpa-onnx / Whisper) replaces
 * this in Phase 1; it deliberately returns an error rather than fake results.
 */
class JudeRecognitionService : RecognitionService() {

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        EventLog.add("Recognition.onStartListening lang=${recognizerIntent.getStringExtra("android.speech.extra.LANGUAGE")}")
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onStopListening(listener: Callback) {
        EventLog.add("Recognition.onStopListening")
    }

    override fun onCancel(listener: Callback) {
        EventLog.add("Recognition.onCancel")
    }
}
