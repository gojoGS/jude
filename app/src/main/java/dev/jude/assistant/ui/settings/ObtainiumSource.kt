package dev.jude.assistant.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/** The repository link Settings hands to Obtainium, and the fallback for phones without it. */
object ObtainiumSource {

    const val REPOSITORY_URL = "https://github.com/gojoGS/jude"
    const val RELEASES_URL = "https://github.com/gojoGS/jude/releases/latest"

    /** Opens Obtainium's add-app screen with the Jude repository prefilled. */
    fun addIntent(): Intent = Intent(Intent.ACTION_VIEW, "obtainium://add/$REPOSITORY_URL".toUri())

    /** Opens the latest GitHub release, where the APK can be downloaded by hand. */
    fun releasesIntent(): Intent = Intent(Intent.ACTION_VIEW, RELEASES_URL.toUri())

    /** Starts [intent] from a visible activity; false when no app on the phone handles it. */
    fun open(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** The App section's two external links, grouped so the hub screen keeps a small signature. */
class ObtainiumActions(
    val openSource: () -> Boolean,
    val openReleases: () -> Unit,
)
