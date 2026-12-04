package dev.jude.assistant.ui.settings

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.R
import dev.jude.assistant.backend.SpotifyAuth
import dev.jude.assistant.backend.SpotifyAuthException
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.ui.navigation.JudeRoute

/** Every settings destination in one place; the host wires this into its NavHost. */
fun NavGraphBuilder.settingsGraph(navController: NavHostController) {
    composable<JudeRoute.Settings> {
        SettingsHubRoute(
            onBack = { navController.popBackStack() },
            onOpenRoute = { route -> navController.navigate(route) },
        )
    }
    composable<JudeRoute.Connection> {
        ConnectionRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.Backend> {
        BackendRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.Voice> {
        VoiceRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.Appearance> {
        AppearanceRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.Integrations> {
        IntegrationsRoute(
            onBack = { navController.popBackStack() },
            onOpenBackend = { navController.navigate(JudeRoute.Backend) },
        )
    }
    composable<JudeRoute.Permissions> {
        PermissionsRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.Reliability> {
        ReliabilityRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.ScreenAwareness> {
        ScreenAwarenessRoute(onBack = { navController.popBackStack() })
    }
    composable<JudeRoute.History> {
        ActionHistoryRoute(onBack = { navController.popBackStack() })
    }
}

@Composable
private fun SettingsHubRoute(
    onBack: () -> Unit,
    onOpenRoute: (JudeRoute) -> Unit,
    viewModel: SettingsHubViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    SettingsHubScreen(
        state = state,
        onBack = onBack,
        onOpenRoute = onOpenRoute,
        onOpenScreenAwareness = { onOpenRoute(JudeRoute.ScreenAwareness) },
        onRequestAssistantRole = {
            val roles = context.getSystemService(android.app.role.RoleManager::class.java)
            if (roles?.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT) == true) {
                runCatching {
                    roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT)
                }.getOrNull()?.let { request ->
                    runCatching { context.startActivity(request) }
                }
            }
        },
        onOpenDeveloperTests = {
            ConversationLaunch.start(context, devTests = true)
        },
        obtainium = ObtainiumActions(
            openSource = { ObtainiumSource.open(context, ObtainiumSource.addIntent()) },
            openReleases = { ObtainiumSource.open(context, ObtainiumSource.releasesIntent()) },
        ),
    )
}

@Composable
private fun ConnectionRoute(
    onBack: () -> Unit,
    viewModel: ConnectionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    ConnectionScreen(
        state = state,
        onBack = onBack,
        onPair = viewModel::pair,
        onTest = viewModel::test,
        onRotate = viewModel::rotate,
        onUnpair = viewModel::unpair,
        onTrustCertificate = viewModel::trustCertificate,
        onDismissNotice = viewModel::dismissNotice,
    )
}

@Composable
private fun BackendRoute(
    onBack: () -> Unit,
    viewModel: BackendViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackendScreen(
        state = state,
        onBack = onBack,
        onUrlChange = viewModel::setUrl,
        onTokenChange = viewModel::setToken,
        onSave = viewModel::save,
        onTest = viewModel::test,
        onConsumeNotice = viewModel::consumeNotice,
    )
}

@Composable
private fun VoiceRoute(
    onBack: () -> Unit,
    viewModel: VoiceSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    VoiceSettingsScreen(
        state = state,
        onBack = onBack,
        onAutoSend = viewModel::setAutoSend,
        onVadGate = viewModel::setVadGate,
        onSpokenReplies = viewModel::setSpokenReplies,
        onSelectDefaultVoice = viewModel::selectDefaultVoice,
        onSelectLanguageVoice = viewModel::selectLanguageVoice,
        onSpeedChange = viewModel::setSpeed,
        onPreview = viewModel::previewLanguage,
        onClearPreviewError = viewModel::clearPreviewError,
        onContinuousMode = viewModel::setContinuousMode,
    )
}

@Composable
private fun AppearanceRoute(
    onBack: () -> Unit,
    viewModel: AppearanceViewModel = hiltViewModel(),
) {
    val theme by viewModel.state.collectAsStateWithLifecycle()
    AppearanceScreen(
        selected = theme,
        onBack = onBack,
        onSelect = viewModel::select,
    )
}

@Suppress("TooGenericExceptionCaught")
@Composable
private fun IntegrationsRoute(
    onBack: () -> Unit,
    onOpenBackend: () -> Unit,
    viewModel: IntegrationsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val noBrowser = stringResource(R.string.toast_spotify_no_browser)
    val disconnected = stringResource(R.string.toast_spotify_disconnected)
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    IntegrationsScreen(
        state = state,
        onBack = onBack,
        onOpenBackend = onOpenBackend,
        onConnectSpotify = {
            try {
                context.startActivity(SpotifyAuth.authIntent(context))
            } catch (error: SpotifyAuthException) {
                Toast.makeText(context, error.message, Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                EventLog.add("Spotify sign-in unavailable: ${error.javaClass.simpleName}")
                Toast.makeText(
                    context,
                    noBrowser,
                    Toast.LENGTH_LONG,
                ).show()
            }
        },
        onDisconnectSpotify = {
            viewModel.disconnectSpotify()
            Toast.makeText(
                context,
                disconnected,
                Toast.LENGTH_SHORT,
            ).show()
        },
    )
}

@Composable
private fun ActionHistoryRoute(
    onBack: () -> Unit,
    viewModel: ActionHistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val cleared = stringResource(R.string.action_history_cleared)
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }
    ActionHistoryScreen(
        state = state,
        onBack = onBack,
        onClear = {
            viewModel.clear()
            Toast.makeText(
                context,
                cleared,
                Toast.LENGTH_SHORT,
            ).show()
        },
    )
}
