package dev.jude.assistant.actions

import android.content.Context

/** The user-facing app name for a package, or the package itself when Android cannot resolve it. */
object AppLabel {
    fun of(context: Context, packageName: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)
}
