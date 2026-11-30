package dev.jude.assistant.actions

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.jude.contracts.ComposeEmailArgs
import dev.jude.contracts.ComposeEmailResult
import dev.jude.contracts.MapsResult
import dev.jude.contracts.OpenAppArgs
import dev.jude.contracts.OpenAppResult
import dev.jude.contracts.OpenMapsArgs
import dev.jude.contracts.OpenUrlArgs
import dev.jude.contracts.OpenUrlResult
import java.util.Locale


/** Intents that open another app: launcher entries, links, email composer and maps. */
class AppActions(context: Context) {

    private val context = context.applicationContext

    private data class AppEntry(val label: String, val packageName: String, val activityName: String)

    fun openApp(args: OpenAppArgs): ActionResult {
        val query = args.name.trim()
        if (query.isEmpty()) return ActionResult(false, "App name is required.")
        val apps = launcherApps()
        if (apps.isEmpty()) {
            return ActionResult(false, "No launchable apps are visible to Jude. Check package visibility.")
        }
        val needle = query.lowercase(Locale.US)
        val exact = apps.filter { it.label.lowercase(Locale.US) == needle || it.packageName == query }
        if (exact.size == 1) return launchApp(exact.first())
        if (exact.size > 1) return chooseApp(query, exact)

        val prefix = apps.filter { it.label.lowercase(Locale.US).startsWith(needle) }
        if (prefix.size == 1) return launchApp(prefix.first())
        if (prefix.size > 1) return chooseApp(query, prefix)

        val contains = apps.filter { it.label.lowercase(Locale.US).contains(needle) }
        if (contains.size == 1) return launchApp(contains.first())
        if (contains.size > 1) return chooseApp(query, contains)

        return ActionResult(false, "No installed app matches \"$query\".")
    }

    fun openUrl(args: OpenUrlArgs): ActionResult {
        val raw = args.url.trim()
        if (raw.isEmpty()) return ActionResult(false, "URL is required.")
        val uri = Uri.parse(raw)
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            return ActionResult(false, "Only http and https URLs can be opened.")
        }
        return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_VIEW, uri)), "Opening the link.", {
            OpenUrlResult(url = raw)
        })
    }

    fun composeEmail(args: ComposeEmailArgs): ActionResult {
        val to = args.to.trim()
        if (to.isEmpty() || to.length > 254 || !to.contains("@")) {
            return ActionResult(false, "A valid email address is required.")
        }
        val subject = args.subject.trim()
        val body = args.body.trim()
        if (subject.length > 200) return ActionResult(false, "Email subject can be at most 200 characters.")
        if (body.length > 2000) return ActionResult(false, "Email body can be at most 2000 characters.")
        val uri = Uri.parse(
            "mailto:" + Uri.encode(to) +
                "?subject=" + Uri.encode(subject) +
                "&body=" + Uri.encode(body),
        )
        return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_SENDTO, uri)), "Opened the email composer.", {
            ComposeEmailResult(
                to = to,
                hasSubject = subject.isNotEmpty(),
                hasBody = body.isNotEmpty(),
            )
        })
    }

    fun openMaps(args: OpenMapsArgs): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty() || query.length > 200) {
            return ActionResult(false, "A map search or destination needs 1 to 200 characters.")
        }
        val navigate = args.navigate
        val mode = args.mode?.trim()?.lowercase(Locale.US)?.ifEmpty { "driving" } ?: "driving"
        if (navigate && mode !in mapModes) {
            return ActionResult(false, "Travel mode must be driving, walking, cycling, or transit.")
        }
        if (!navigate) {
            val uri = Uri.parse("geo:0,0?q=" + Uri.encode(query))
            return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_VIEW, uri)), "Opened maps for \"$query\".", {
                MapsResult(query = query)
            })
        }
        return ActionLaunch.open(context, navigationIntents(query, mode), "Opened $mode navigation to \"$query\".", {
            MapsResult(query = query, navigate = true, mode = mode)
        })
    }

    private fun chooseApp(query: String, candidates: List<AppEntry>): ActionResult {
        val distinct = candidates.distinctBy { it.packageName }.take(5)
        val names = distinct.joinToString(", ") { it.label }
        return ActionResult(
            false,
            "Several apps match \"$query\": $names. Ask which one the user meant.",
            OpenAppResult(candidates = distinct.map { it.label }),
        )
    }

    private fun launchApp(app: AppEntry): ActionResult {
        if (ActionSettings.isPackageBlocked(context, app.packageName)) {
            return ActionResult(
                false,
                "${app.label} is blocked in Jude settings, so I cannot open it.",
                OpenAppResult(packageName = app.packageName),
            )
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return ActionLaunch.open(context, listOf(intent), "Opening ${app.label}.", {
            OpenAppResult(packageName = app.packageName, label = app.label)
        })
    }

    private fun launcherApps(): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val activityInfo = info.activityInfo ?: return@mapNotNull null
                    AppEntry(
                        label = info.loadLabel(pm).toString(),
                        packageName = activityInfo.packageName,
                        activityName = activityInfo.name,
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.US) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Navigation intents in preference order. `google.navigation:` starts turn-by-turn driving or
     * walking navigation in Google Maps directly; the directions URL covers transit and the case
     * where Maps is not installed and another maps app or browser has to handle the route.
     */
    private fun navigationIntents(query: String, mode: String): List<Intent> {
        val encoded = Uri.encode(query)
        val intents = ArrayList<Intent>(3)
        val appMode = when (mode) {
            "driving" -> "d"
            "walking" -> "w"
            "cycling" -> "b"
            else -> null
        }
        if (appMode != null) {
            val uri = Uri.parse("google.navigation:q=$encoded&mode=$appMode")
            intents.add(Intent(Intent.ACTION_VIEW, uri).setPackage(GOOGLE_MAPS_PACKAGE))
        }
        val travelMode = when (mode) {
            "walking" -> "walking"
            "cycling" -> "bicycling"
            "transit" -> "transit"
            else -> "driving"
        }
        val route = Uri.parse(
            "https://www.google.com/maps/dir/?api=1&destination=$encoded" +
                "&travelmode=$travelMode&dir_action=navigate",
        )
        intents.add(Intent(Intent.ACTION_VIEW, route).setPackage(GOOGLE_MAPS_PACKAGE))
        // If Google Maps is missing or disabled, let any maps app or browser open the route.
        intents.add(Intent(Intent.ACTION_VIEW, route))
        return intents
    }

    companion object {
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
        private val mapModes = setOf("driving", "walking", "cycling", "transit")
    }
}
