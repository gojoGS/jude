package dev.jude.assistant.ui.car

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R

/**
 * Wires the car surface to the session and to the platform.
 *
 * The Android-only pieces live here: the mic permission the conversation screen also asks for, the
 * keep-screen-on flag, and the resume/pause pair that borrows spoken replies and stops capture.
 */
@Composable
internal fun CarModeRoute(
    onExit: () -> Unit,
    viewModel: CarModeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val micDenied = stringResource(R.string.car_mode_mic_required)
    val micPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startTalk()
        } else {
            Toast.makeText(context, micDenied, Toast.LENGTH_SHORT).show()
        }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onScreenResumed()
        onPauseOrDispose { viewModel.onScreenPaused() }
    }
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    CarModeScreen(
        phase = state.phase,
        action = state.action,
        onPrimary = {
            if (state.action == CarAction.TALK && !context.hasRecordAudio()) {
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                viewModel.onPrimary()
            }
        },
        onSilence = viewModel::onSilence,
        onExit = onExit,
    )
}

private fun Context.hasRecordAudio(): Boolean =
    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
