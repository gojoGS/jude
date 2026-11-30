package dev.jude.assistant.ui.briefings

import android.Manifest
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.briefing.BRIEFING_RUN_ACTION

@Composable
internal fun BriefingsRoute(
    onBack: () -> Unit,
    viewModel: BriefingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val latestState = rememberUpdatedState(state)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    // A run can finish while this screen is open; redraw the last-run lines without a resume.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context, viewModel) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                viewModel.refresh()
            }
        }
        var registered = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    ContextCompat.registerReceiver(
                        context,
                        receiver,
                        IntentFilter(BRIEFING_RUN_ACTION),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                    registered = true
                }

                Lifecycle.Event.ON_STOP -> {
                    if (registered) {
                        runCatching { context.unregisterReceiver(receiver) }
                        registered = false
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.onNotificationPermissionResult()
    }
    LaunchedEffect(state.pendingNotificationPermission) {
        if (state.pendingNotificationPermission) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            viewModel.onNotificationPermissionRequested()
        }
    }
    val callbacks = remember(viewModel, context) {
        object : BriefingsCallbacks by viewModel {
            override fun pickQuietStart() {
                val minutes = latestState.value.quietStartMinutes
                showTimePicker(context, minutes) { picked ->
                    viewModel.setQuietStart(picked)
                }
            }

            override fun pickQuietEnd() {
                val minutes = latestState.value.quietEndMinutes
                showTimePicker(context, minutes) { picked ->
                    viewModel.setQuietEnd(picked)
                }
            }

            override fun pickEditorTime() {
                val editor = latestState.value.editor ?: return
                showTimePicker(context, editor.hour * 60 + editor.minute) { picked ->
                    viewModel.setEditorTime(picked / 60, picked % 60)
                }
            }
        }
    }
    BriefingsScreen(state = state, onBack = onBack, callbacks = callbacks)
}

private fun showTimePicker(
    context: android.content.Context,
    minutes: Int,
    onPicked: (Int) -> Unit,
) {
    val hour = (minutes / 60) % 24
    val minute = minutes % 60
    TimePickerDialog(
        context,
        { _, selectedHour, selectedMinute -> onPicked(selectedHour * 60 + selectedMinute) },
        hour,
        minute,
        true,
    ).show()
}
