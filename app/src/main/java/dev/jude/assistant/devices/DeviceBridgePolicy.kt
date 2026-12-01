package dev.jude.assistant.devices

import android.content.Context
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.BackendConfig


/**
 * The one rule for whether the action bridge may run: actions are on and there is a backend to
 * reach.
 *
 * The background switch does not decide this. It only decides whether the bridge keeps running
 * once no screen is visible. An app with a visible activity is always allowed to start its
 * foreground service, so the bridge can come back after an update, a force-stop, or an OEM
 * cleaner without the user finding a switch.
 */
object DeviceBridgePolicy {

    fun canRun(configured: Boolean, actionsEnabled: Boolean): Boolean =
        configured && actionsEnabled

    fun canRun(context: Context): Boolean =
        canRun(BackendConfig(context).isConfigured, ActionSettings.actionsEnabled(context))

    /** A start with no screen visible also needs the user's background switch. */
    fun canRunInBackground(
        configured: Boolean,
        actionsEnabled: Boolean,
        backgroundEnabled: Boolean,
    ): Boolean = canRun(configured, actionsEnabled) && backgroundEnabled

    fun canRunInBackground(context: Context): Boolean =
        canRun(context) && ActionSettings.backgroundEnabled(context)
}
