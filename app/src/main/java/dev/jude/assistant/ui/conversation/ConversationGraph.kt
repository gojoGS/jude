package dev.jude.assistant.ui.conversation

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.jude.assistant.R
import dev.jude.assistant.actions.ConfirmationGate
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.reminders.ReminderTools
import dev.jude.assistant.ui.navigation.JudeRoute
import dev.jude.contracts.CancelReminderArgs
import kotlinx.coroutines.delay

/**
 * The assistant surface destination.
 *
 * [entry] is built by the host from its Intent; the route applies it once. Everything Android-only
 * — the mic permission, the file picker, the share chooser, and opening an attachment — is wired
 * here so the screen stays a pure function of state and actions.
 */
@Composable
internal fun ConversationRoute(
    entry: ConversationEntry,
    onOpenConversation: (String) -> Unit,
    onOpenList: () -> Unit,
    onOpenSettings: () -> Unit,
    onEntryConsumed: () -> Unit = {},
    viewModel: ConversationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val startupError = stringResource(R.string.conversation_error_backend_missing)
    val activity = context.findActivity()

    var pendingAudio by remember { mutableStateOf<PendingAudio?>(null) }
    val micPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val next = pendingAudio
        pendingAudio = null
        if (granted && next != null) {
            viewModel.onCommand(
                when (next) {
                    PendingAudio.LISTEN -> ConversationCommand.StartListening
                    PendingAudio.DICTATION -> ConversationCommand.StartDictation
                },
            )
        } else if (!granted) {
            Toast.makeText(context, R.string.conversation_error_mic_required, Toast.LENGTH_SHORT).show()
        }
    }
    val requestMic: (PendingAudio) -> Unit = { pending ->
        if (context.hasRecordAudio()) {
            viewModel.onCommand(
                when (pending) {
                    PendingAudio.LISTEN -> ConversationCommand.StartListening
                    PendingAudio.DICTATION -> ConversationCommand.StartDictation
                },
            )
        } else {
            pendingAudio = pending
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val attachmentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? -> uri?.let(viewModel::loadAttachment) }

    val callbacks = remember(context, activity, onOpenConversation, onOpenList, onOpenSettings) {
        ConversationRouteCallbacks(
            share = { shareTranscript(context, viewModel.sharePayload()) },
            chooseAttachment = {
                viewModel.chooseAttachment { types -> attachmentPicker.launch(types) }
            },
            openAttachment = { attachment ->
                if (activity != null) viewModel.openAttachment(activity, attachment)
            },
            openConversation = onOpenConversation,
            openList = onOpenList,
            openSettings = onOpenSettings,
            startListening = { requestMic(PendingAudio.LISTEN) },
            startDictation = { requestMic(PendingAudio.DICTATION) },
            cancelTimer = { id -> cancelTimer(context, id) },
        )
    }
    val actions = remember(viewModel, callbacks) {
        ConversationActionsAdapter(viewModel = viewModel, callbacks = callbacks)
    }

    val host = remember(viewModel) {
        object : ConfirmationGate.Host {
            override fun showConfirmation(request: ConfirmationRequest, onResult: (Boolean) -> Unit) =
                viewModel.showConfirmation(request, onResult)

            override fun dismissConfirmation() = viewModel.dismissConfirmation()
        }
    }
    DisposableEffect(host) {
        ConfirmationGate.attach(host)
        onDispose { ConfirmationGate.detach(host) }
    }

    LaunchedEffect(viewModel) {
        viewModel.applyAutoSend()
        viewModel.showStartupError(startupError)
    }
    LaunchedEffect(entry) {
        viewModel.applyEntry(entry)
        if (entry.voiceEntry) {
            viewModel.onCommand(ConversationCommand.SetMode(false))
            requestMic(PendingAudio.LISTEN)
        }
        // The host's entry is one-shot: clearing it here keeps a later plain navigation from
        // staging the same draft again.
        onEntryConsumed()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LifecycleResumeEffect(viewModel) {
        viewModel.onScreenResumed()
        viewModel.applyPendingCapture()
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.probeBackend()
                delay(PROBE_INTERVAL_MS)
            }
        }
    }
    LifecycleResumeEffect(viewModel, state.conversationId) {
        viewModel.onScreenVisibility(state.conversationId)
        onPauseOrDispose { viewModel.onScreenVisibility(null) }
    }

    DisposableEffect(viewModel) {
        viewModel.startActionChips()
        onDispose { viewModel.stopActionChips() }
    }

    ConversationScreen(state = state, actions = actions)
}

/** Host callbacks the route owns; the adapter forwards every screen command to one of them. */
private class ConversationRouteCallbacks(
    val share: () -> Unit,
    val chooseAttachment: () -> Unit,
    val openAttachment: (AttachmentMeta) -> Unit,
    val openConversation: (String) -> Unit,
    val openList: () -> Unit,
    val openSettings: () -> Unit,
    val startListening: () -> Unit,
    val startDictation: () -> Unit,
    val cancelTimer: (Long) -> Unit,
)

/** One remembered adapter so the screen's lambdas stay stable across recompositions. */
private class ConversationActionsAdapter(
    private val viewModel: ConversationViewModel,
    private val callbacks: ConversationRouteCallbacks,
) : ConversationActions {

    override fun send(text: String) = viewModel.onCommand(ConversationCommand.Send(text))

    override fun stop() = viewModel.onCommand(ConversationCommand.Stop)

    override fun cancelTurn() = viewModel.onCommand(ConversationCommand.CancelTurn)

    override fun pauseResume() = viewModel.onCommand(ConversationCommand.PauseResume)

    override fun toggleTextMode(): Boolean = viewModel.toggleTextMode()

    override fun setMode(text: Boolean) = viewModel.onCommand(ConversationCommand.SetMode(text))

    override fun startListening() = callbacks.startListening.invoke()

    override fun stopListening() = viewModel.onCommand(ConversationCommand.StopListening)

    override fun startDictation() = callbacks.startDictation.invoke()

    override fun stopDictation() = viewModel.onCommand(ConversationCommand.StopDictation)

    override fun chooseAttachment() = callbacks.chooseAttachment.invoke()

    override fun takePhoto() = viewModel.onCommand(ConversationCommand.TakePhoto)

    override fun clearAttachment() = viewModel.onCommand(ConversationCommand.ClearAttachment)

    override fun openAttachment(attachment: AttachmentMeta) = callbacks.openAttachment.invoke(attachment)

    override fun regenerate(messageId: Long) =
        viewModel.onCommand(ConversationCommand.Regenerate(messageId))

    override fun openConversation(id: String) = callbacks.openConversation.invoke(id)

    override fun retryQueued(requestId: String) =
        viewModel.onCommand(ConversationCommand.RetryQueued(requestId))

    override fun cancelQueued(requestId: String) =
        viewModel.onCommand(ConversationCommand.CancelQueued(requestId))

    override fun cancelTimer(id: Long) = callbacks.cancelTimer.invoke(id)

    override fun openList() = callbacks.openList.invoke()

    override fun openSettings() = callbacks.openSettings.invoke()

    override fun shareTranscript() = callbacks.share.invoke()

    override fun confirm(allowed: Boolean) = viewModel.onCommand(ConversationCommand.Confirm(allowed))

    override fun dismissConfirmation() = viewModel.onCommand(ConversationCommand.DismissConfirmation)

    override fun clearScreen() = viewModel.onCommand(ConversationCommand.ClearScreen)

    override fun readScreen() = viewModel.readScreen()

    override fun readScreenScreenshot() = viewModel.readScreenScreenshot()

    override fun confirmReadScreen() = viewModel.confirmReadScreen()

    override fun dismissReadScreen() = viewModel.dismissReadScreen()

    override fun setComposer(text: String) =
        viewModel.onCommand(ConversationCommand.SetComposer(text))

    override fun toggleChip(messageId: Long) =
        viewModel.onCommand(ConversationCommand.ToggleChip(messageId))

    override fun toggleAttachment(messageId: Long) =
        viewModel.onCommand(ConversationCommand.ToggleAttachment(messageId))

    override fun acceptMemorySuggestion(id: Long, rememberedText: String) =
        viewModel.acceptMemorySuggestion(id, rememberedText)

    override fun editAsText() = viewModel.onCommand(ConversationCommand.EditAsText)

    override fun newConversation() = viewModel.onCommand(ConversationCommand.NewConversation)

    override fun orbTap() = viewModel.onCommand(ConversationCommand.OrbTap)

    override fun dismissDevPanel() = viewModel.onCommand(ConversationCommand.DismissDevPanel)

    override fun devSpeak(text: String, language: String) =
        viewModel.onCommand(ConversationCommand.DevSpeak(text, language))

    override fun devLoopback(phrase: String, language: String) =
        viewModel.onCommand(ConversationCommand.DevLoopback(phrase, language))
}

private enum class PendingAudio {
    LISTEN,
    DICTATION,
}

/** How often the visible screen re-probes `/health` for the offline hint. */
private const val PROBE_INTERVAL_MS = 15_000L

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

private fun shareTranscript(context: Context, payload: SharePayload?) {
    if (payload == null) {
        Toast.makeText(context, R.string.conversation_share_unavailable, Toast.LENGTH_SHORT).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, payload.title)
        putExtra(Intent.EXTRA_TEXT, payload.text)
    }
    val chooser = Intent.createChooser(send, context.getString(R.string.conversation_share))
    runCatching { context.startActivity(chooser) }
        .onFailure {
            Toast.makeText(context, R.string.conversation_share_failed, Toast.LENGTH_SHORT).show()
        }
}

private fun cancelTimer(context: Context, id: Long) {
    val result = ReminderTools(context).cancelReminder(CancelReminderArgs(id))
    val message = if (result.ok) {
        context.getString(R.string.card_timer_cancelled)
    } else {
        result.message
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

/** Registers the assistant surface with the navigation host. */
fun NavGraphBuilder.conversationGraph(
    navController: NavHostController,
    startEntry: State<ConversationEntry>,
    onStartEntryConsumed: () -> Unit,
) {
    composable<JudeRoute.Conversation> { backStackEntry ->
        val route = backStackEntry.toRoute<JudeRoute.Conversation>()
        val launch = startEntry.value
        // A one-shot hand-off keeps its own (possibly absent) target: a share or dev-panel open
        // must not pull the screen back to the route's launch conversation after the user has
        // moved on. A plain entry adopts the route id so in-app navigation selects its thread.
        val entry = if (launch.hasOneShot) launch else {
            launch.copy(conversationId = launch.conversationId ?: route.conversationId)
        }
        ConversationRoute(
            entry = entry,
            onOpenConversation = { id -> navController.navigate(JudeRoute.Conversation(id)) },
            onOpenList = { navController.navigate(JudeRoute.Conversations) },
            onOpenSettings = { navController.navigate(JudeRoute.Settings) },
            onEntryConsumed = onStartEntryConsumed,
        )
    }
}

/** True when the entry carries something the conversation screen must act on once. */
private val ConversationEntry.hasOneShot: Boolean
    get() = voiceEntry || stagedText != null || stagedImages.isNotEmpty() || devTests
