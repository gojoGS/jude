package dev.jude.assistant

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory + logcat event log so spike results are observable both on screen
 * and via `adb logcat -s JUDE`.
 */
object EventLog {
    private const val TAG = "JUDE"
    private const val MAX_LINES = 300

    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    var onChange: ((String) -> Unit)? = null

    fun add(message: String) {
        val line = "${fmt.format(Date())} $message"
        Log.i(TAG, message)
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
        onChange?.invoke(line)
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }
}
