package dev.jude.assistant.actions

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
        fun showConfirmation(request: ConfirmationRequest, onResult: (Boolean) -> Unit)
        fun dismissConfirmation()
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var host: Host? = null

    /** Callback of the request currently on screen; null when nothing is pending. */
    private var pending: ((Boolean, Boolean) -> Unit)? = null

    private val timeout = Runnable {
        // Resolve before dismissing: the screen reports its dismissal through the same callback,
        // which would otherwise mark a timeout as an answer.
        resolve(allowed = false, answered = false)
        host?.dismissConfirmation()
    }

    fun attach(newHost: Host) {
        host = newHost
    }

    fun detach(oldHost: Host) {
        if (host !== oldHost) return
        host = null
        // Leaving the screen must not leave the agent blocked for two minutes.
        if (pending != null) resolve(allowed = false, answered = false)
    }

    /**
     * Ask the user. Returns false when no screen is available or another prompt is already open;
     * the caller then returns a clear failure to the agent. [onResult] gets `answered = false` when
     * the sheet timed out or its screen went away, so that is not mistaken for a decline.
     */
    fun request(
        request: ConfirmationRequest,
        timeoutMs: Long = TIMEOUT_MS,
        onResult: (allowed: Boolean, answered: Boolean) -> Unit,
    ): Boolean {
        val current = host ?: return false
        if (pending != null) return false
        pending = onResult
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, timeoutMs)
        current.showConfirmation(request) { allowed -> resolve(allowed, answered = true) }
        return true
    }

    private fun resolve(allowed: Boolean, answered: Boolean) {
        val callback = pending ?: return
        pending = null
        main.removeCallbacks(timeout)
        callback(allowed, answered)
    }
}
