package dev.jude.assistant.devices

import android.content.Context
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.BackendConfig


/**
 * The one rule for whether the action bridge may run: actions are on, there is a backend to
 * reach, and the user has not stopped the bridge from its notification.
 *
 * The background switch does not decide this. It only decides whether the bridge keeps running
 * once no screen is visible. An app with a visible activity is always allowed to start its
 * foreground service, so the bridge can come back after an update, a force-stop, or an OEM
 * cleaner without the user finding a switch.
 *
 * A stop from the notification outranks those automatic starts. Without that, the next resume
 * would undo the stop, and the notification's Stop button would do nothing the user can see.
 */
object DeviceBridgePolicy {

    fun canRun(configured: Boolean, actionsEnabled: Boolean, stopped: Boolean): Boolean =
        configured && actionsEnabled && !stopped

    fun canRun(context: Context): Boolean = canRun(
        configured = BackendConfig(context).isConfigured,
        actionsEnabled = ActionSettings.actionsEnabled(context),
        stopped = ActionSettings.bridgeStopped(context),
    )

    /** A start with no screen visible also needs the user's background switch. */
    fun canRunInBackground(
        configured: Boolean,
        actionsEnabled: Boolean,
        backgroundEnabled: Boolean,
        stopped: Boolean,
    ): Boolean = canRun(configured, actionsEnabled, stopped) && backgroundEnabled

    fun canRunInBackground(context: Context): Boolean =
        canRun(context) && ActionSettings.backgroundEnabled(context)
}
