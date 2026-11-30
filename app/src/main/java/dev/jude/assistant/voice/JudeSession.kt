package dev.jude.assistant.voice

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.theme.JudeSkin
import dev.jude.assistant.theme.ThemeStore


/**
 * Thin assistant session: the system gesture starts this session, and the session hands the
 * interaction to the product conversation screen in a voice-entry mode.
 *
 * The session window must be drawn, and its surface visible, before the activity starts. HyperOS
 * aborts background activity starts from the assistant process, even through
 * startAssistantActivity, until the app has a visible window. Waiting one frame plus a short surface
 * delay is what makes the handoff land.
 */
class JudeSession(context: Context) : VoiceInteractionSession(context) {

    private var launched = false

    override fun onCreate() {
        super.onCreate()
        EventLog.add("VISession.onCreate")
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        EventLog.add("VISession.onShow flags=0x${Integer.toHexString(showFlags)}")
        if (launched) return

        setUiEnabled(true)
        val themed = androidx.appcompat.view.ContextThemeWrapper(
            context,
            ThemeStore.current(context).styleRes,
        )
        val content = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            background = JudeSkin(themed).backdrop()
        }
        setContentView(content)

        val observer = content.viewTreeObserver
        observer.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                content.post {
                    if (observer.isAlive) observer.removeOnDrawListener(this)
                    content.postDelayed({ launchConversation() }, SURFACE_DELAY_MS)
                }
            }
        })
        // Safety net for the case where the draw callback never fires.
        content.postDelayed({ launchConversation() }, FIRST_FRAME_TIMEOUT_MS)
    }

    private fun launchConversation() {
        if (launched) return
        launched = true

        val intent = ConversationLaunch.intent(context, voiceEntry = true)
        try {
            startAssistantActivity(intent)
            EventLog.add("VISession.startAssistantActivity ok")
        } catch (
            // Activity launch failures are platform-internal; log and try the fallback.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            EventLog.add("VISession.startAssistantActivity failed: ${expected.javaClass.simpleName}: ${expected.message}")
            try {
                context.startActivity(intent)
                EventLog.add("VISession.startActivity fallback ok")
            } catch (
                // The fallback has nothing further to try.
                @Suppress("TooGenericExceptionCaught") expectedFallback: Exception,
            ) {
                EventLog.add(
                    "VISession.startActivity fallback failed: " +
                        "${expectedFallback.javaClass.simpleName}: ${expectedFallback.message}",
                )
            }
        } finally {
            finish()
        }
    }

    override fun onHide() {
        EventLog.add("VISession.onHide")
        super.onHide()
    }

    override fun onDestroy() {
        EventLog.add("VISession.onDestroy")
        super.onDestroy()
    }

    private companion object {
        /** Time for the session window surface to become visible before the activity start. */
        const val SURFACE_DELAY_MS = 220L
        const val FIRST_FRAME_TIMEOUT_MS = 900L
    }
}
