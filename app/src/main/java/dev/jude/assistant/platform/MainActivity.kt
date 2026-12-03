package dev.jude.assistant.platform

import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dagger.hilt.android.AndroidEntryPoint
import dev.jude.assistant.capture.CaptureStaging
import dev.jude.assistant.capture.ScreenTileHandoff
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.ui.conversation.ConversationEntry
import dev.jude.assistant.ui.navigation.JudeNavHost
import dev.jude.assistant.ui.navigation.JudeRoute
import dev.jude.assistant.ui.navigation.JudeRouteNames
import dev.jude.assistant.ui.theme.JudeThemeHost
import dev.jude.assistant.voice.VoiceEntry
import javax.inject.Inject


/**
 * The Compose host and the launcher for the assistant.
 *
 * The activity translates its intent into one [ConversationEntry] so the conversation screen never
 * reads an Intent. The entry is one-shot: the navigation host reports when it has been applied, and
 * a later plain launch or rotation cannot stage the same content again. Window behavior that only
 * an Activity can perform (lock-screen flags and keyguard dismissal) stays here; listening still
 * starts from the entry only after the window has focus.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settings: SettingsRepository

    /** The current launch parameters, consumed by the conversation destination. */
    private var entry by mutableStateOf(ConversationEntry())

    /** Available after the first composition; [onNewIntent] navigates through it. */
    private var navController: NavHostController? = null

    /** Set when a voice entry must wait for the keyguard or the first window focus. */
    private var voiceEntryPending = false

    /** True when this host start is the Quick Settings tile handoff claimed below. */
    private var screenTileEntry = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = readEntry(intent, freshLaunch = savedInstanceState == null)
        entry = incoming.copy(voiceEntry = false)
        if (incoming.voiceEntry) beginVoiceEntry()

        setContent {
            JudeThemeHost(settings) { theme ->
                LaunchedEffect(theme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                        ) { theme.isDark },
                        navigationBarStyle = SystemBarStyle.auto(
                            Color.TRANSPARENT,
                            Color.TRANSPARENT,
                        ) { theme.isDark },
                    )
                }
                val controller = rememberNavController()
                navController = controller
                JudeNavHost(
                    navController = controller,
                    startEntry = entry,
                    startRoute = JudeRouteNames.from(intent.getStringExtra(JudeRouteNames.EXTRA_ROUTE)),
                    onStartEntryConsumed = { entry = ConversationEntry() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = readEntry(intent, freshLaunch = true)
        entry = incoming.copy(voiceEntry = false)
        // The debug harness names a screen with a route extra; a live host must still honor it.
        JudeRouteNames.from(intent.getStringExtra(JudeRouteNames.EXTRA_ROUTE))?.let { route ->
            navController?.navigate(route) { launchSingleTop = true }
        }
        val onConversation = runCatching {
            navController?.currentBackStackEntry?.toRoute<JudeRoute.Conversation>()
        }.getOrNull() != null
        val target = when {
            incoming.conversationId != null -> JudeRoute.Conversation(incoming.conversationId)
            (incoming.hasContent || screenTileEntry) && !onConversation ->
                JudeRoute.Conversation()
            else -> null
        }
        target?.let { route -> navController?.navigate(route) { launchSingleTop = true } }
        if (incoming.voiceEntry) beginVoiceEntry()
    }

    /**
     * A voice entry must be audible from the lock screen. HyperOS does not let a third-party window
     * sit above its lock screen, so the keyguard is asked to step aside; on a secure lock that
     * becomes the unlock prompt, and the turn waits for window focus instead of capturing behind it.
     */
    private fun beginVoiceEntry() {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) {
            voiceEntryPending = true
            keyguard.requestDismissKeyguard(this, null)
        } else if (hasWindowFocus()) {
            entry = entry.copy(voiceEntry = true)
        } else {
            voiceEntryPending = true
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && voiceEntryPending) {
            voiceEntryPending = false
            entry = entry.copy(voiceEntry = true)
        }
    }

    override fun onStop() {
        // A voice entry that never got past the lock screen must not open the mic later.
        voiceEntryPending = false
        super.onStop()
    }

    /**
     * Reads and removes the one-shot extras so rotation and plain launches stay plain.
     *
     * A fresh host start that is not the tile handoff clears a capture left by a launch that never
     * completed, so a later plain open cannot attach it. A recreated activity keeps an unconsumed
     * handoff; the conversation still consumes it exactly once.
     */
    private fun readEntry(source: Intent?, freshLaunch: Boolean): ConversationEntry {
        if (source == null) {
            if (freshLaunch) ScreenTileHandoff.clear()
            return ConversationEntry()
        }
        screenTileEntry = ScreenTileHandoff.claimIntent(source)
        if (freshLaunch && !screenTileEntry) ScreenTileHandoff.clear()
        // The tile and shortcut carry the action; the assistant session and the shared launch
        // helper carry the extra. Either one means the user asked to talk.
        val voiceEntry = VoiceEntry.isVoiceEntry(
            source.action,
            source.getBooleanExtra(ConversationLaunch.EXTRA_VOICE_ENTRY, false),
        )
        source.removeExtra(ConversationLaunch.EXTRA_VOICE_ENTRY)
        if (source.action == VoiceEntry.ACTION_TALK) source.action = null

        val conversationId = source.getStringExtra(ConversationLaunch.EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
        source.removeExtra(ConversationLaunch.EXTRA_CONVERSATION_ID)

        val devTests = source.getBooleanExtra(ConversationLaunch.EXTRA_DEV_TESTS, false)
        source.removeExtra(ConversationLaunch.EXTRA_DEV_TESTS)

        val staged = CaptureStaging.consume(source)
        return ConversationEntry(
            voiceEntry = voiceEntry,
            stagedText = staged.text.ifEmpty { null },
            stagedImages = staged.imagePaths,
            devTests = devTests,
            conversationId = conversationId,
        )
    }

    private val ConversationEntry.hasContent: Boolean
        get() = voiceEntry ||
            stagedText != null ||
            stagedImages.isNotEmpty() ||
            devTests
}
