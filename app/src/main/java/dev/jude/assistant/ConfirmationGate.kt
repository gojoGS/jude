package dev.jude.assistant

import android.os.Handler
import android.os.Looper

/**
 * One confirmation sheet at a time, shown by whichever screen is in front.
 *
 * The device bridge runs in a foreground service, so it cannot open a dialog by itself. The
 * conversation screen registers as [Host] while it is resumed; a request with no host fails
 * immediately so the agent can say the phone needs Jude open instead of hanging.
 */
object ConfirmationGate {

    const val TIMEOUT_MS = 120_000L

    interface Host {
        fun showConfirmation(title: String, message: String, onResult: (Boolean) -> Unit)
        fun dismissConfirmation()
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var host: Host? = null

    /** Callback of the request currently on screen; null when nothing is pending. */
    private var pending: ((Boolean) -> Unit)? = null

    private val timeout = Runnable {
        host?.dismissConfirmation()
        resolve(false)
    }

    fun attach(newHost: Host) {
        host = newHost
    }

    fun detach(oldHost: Host) {
        if (host !== oldHost) return
        host = null
        // Leaving the screen must not leave the agent blocked for two minutes.
        if (pending != null) resolve(false)
    }

    /**
     * Ask the user. Returns false when no screen is available or another prompt is already open;
     * the caller then returns a clear failure to the agent.
     */
    fun request(
        title: String,
        message: String,
        timeoutMs: Long = TIMEOUT_MS,
        onResult: (Boolean) -> Unit,
    ): Boolean {
        val current = host ?: return false
        if (pending != null) return false
        pending = onResult
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, timeoutMs)
        current.showConfirmation(title, message) { allowed -> resolve(allowed) }
        return true
    }

    private fun resolve(allowed: Boolean) {
        val callback = pending ?: return
        pending = null
        main.removeCallbacks(timeout)
        callback(allowed)
    }
}
