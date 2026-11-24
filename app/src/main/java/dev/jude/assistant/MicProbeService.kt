package dev.jude.assistant

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.Process
import kotlin.concurrent.thread

/**
 * Spike target B: can an ordinary app hold a microphone foreground service on Android 15,
 * including when started from the background (which is what a hotword service would need)?
 */
class MicProbeService : Service() {

    private val channelId = "jude-mic-probe"
    private var worker: Thread? = null

    @Volatile
    private var running = false

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(channelId, getString(R.string.mic_channel), NotificationManager.IMPORTANCE_LOW),
        )
        EventLog.add("MicProbe.onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val durationMs = intent?.getLongExtra(EXTRA_DURATION_MS, DEFAULT_DURATION_MS) ?: DEFAULT_DURATION_MS
        EventLog.add("MicProbe.onStartCommand startId=$startId flags=$flags duration=${durationMs}ms")
        val notification: Notification = Notification.Builder(this, channelId)
            .setContentTitle("Jude mic probe")
            .setContentText("Recording briefly to test background mic access")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(7, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(7, notification)
            }
            EventLog.add("MicProbe.startForeground ok")
        } catch (e: Exception) {
            EventLog.add("MicProbe.startForeground FAILED: ${e.javaClass.simpleName}: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        if (running) return START_NOT_STICKY
        running = true
        worker = thread(name = "jude-mic-probe") { record(durationMs) }
        return START_NOT_STICKY
    }

    // Diagnostic probe only; the AudioRecord construction below already catches SecurityException
    // when RECORD_AUDIO was revoked between the start request and the constructor.
    @SuppressLint("MissingPermission")
    private fun record(durationMs: Long) {
        val sampleRate = 16_000
        val opMode = try {
            val ops = getSystemService(AppOpsManager::class.java)
            ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_RECORD_AUDIO,
                Process.myUid(),
                packageName,
            )
        } catch (e: Exception) {
            -1
        }
        EventLog.add("MicProbe mic appop=$opMode (0=allowed)")

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, sampleRate * 2),
            )
        } catch (e: Exception) {
            EventLog.add("MicProbe ctor failed: ${e.javaClass.simpleName}: ${e.message}")
            finishProbe()
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            EventLog.add("MicProbe NOT initialized state=${recorder.state}")
            recorder.release()
            finishProbe()
            return
        }

        try {
            recorder.startRecording()
            EventLog.add("MicProbe recording started (background FGS)")
            val buffer = ShortArray(sampleRate / 2)
            val deadline = System.currentTimeMillis() + durationMs
            var lastReport = 0L
            var peakWindow = 0
            while (running && System.currentTimeMillis() < deadline) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    for (i in 0 until read) {
                        val abs = kotlin.math.abs(buffer[i].toInt())
                        if (abs > peakWindow) peakWindow = abs
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 2_000) {
                        EventLog.add("MicProbe level peak=$peakWindow")
                        lastReport = now
                        peakWindow = 0
                    }
                } else if (read < 0) {
                    EventLog.add("MicProbe read error=$read")
                    break
                }
            }
            EventLog.add("MicProbe loop finished")
        } catch (e: SecurityException) {
            EventLog.add("MicProbe SecurityException: ${e.message}")
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
            finishProbe()
        }
    }

    private fun finishProbe() {
        running = false
        EventLog.add("MicProbe.finishProbe")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        EventLog.add("MicProbe.onDestroy")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_DURATION_MS = "dev.jude.assistant.extra.DURATION_MS"
        const val DEFAULT_DURATION_MS = 15_000L
    }
}
