package dev.jude.assistant.ui.rules

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R

@Composable
internal fun NotificationRulesRoute(
    onBack: () -> Unit,
    onOpenBriefings: () -> Unit,
    viewModel: NotificationRulesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    LaunchedEffect(state.notice) {
        val message = when (state.notice) {
            NotificationRuleNotice.SAVED -> R.string.notif_rules_edited
            NotificationRuleNotice.DELETED -> R.string.notif_rules_deleted
            null -> null
        }
        if (message != null) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.consumeNotice()
        }
    }
    val callbacks = remember(viewModel, onOpenBriefings) {
        object : NotificationRulesCallbacks by viewModel {
            override fun openBriefings() = onOpenBriefings()
        }
    }
    NotificationRulesScreen(state = state, onBack = onBack, callbacks = callbacks)
}
