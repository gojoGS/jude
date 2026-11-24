package dev.jude.assistant

import android.content.Context

sealed interface BackendSaveResult {
    data class Saved(val connection: BackendConnection) : BackendSaveResult

    data class InvalidUrl(val problem: BackendUrlProblem) : BackendSaveResult

    data object MissingToken : BackendSaveResult
}

/**
 * The runtime source of truth for the backend endpoint.
 *
 * Values saved from Settings > Integrations > Backend connection override the build defaults
 * from `local.properties`, so a release build connects without being rebuilt. The token lives in
 * private SharedPreferences; Android backup is disabled in the manifest, so it stays on the
 * device. It is not encrypted at rest (the OS app sandbox is the boundary), and it is never
 * logged, toasted, or copied by this class.
 */
class BackendConfig(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The effective endpoint: saved values first, then [BuildConfig] from the build. */
    val connection: BackendConnection
        get() = resolveBackendConnection(
            savedUrl = prefs.getString(KEY_URL, null),
            savedToken = prefs.getString(KEY_TOKEN, null),
            defaultUrl = BuildConfig.BACKEND_URL,
            defaultToken = BuildConfig.BACKEND_TOKEN,
        )

    val isConfigured: Boolean get() = connection.isConfigured

    /**
     * Stores a normalized endpoint. Saving two blank fields clears the override so the build
     * default applies again; a URL without a token (or the reverse) is rejected instead of
     * leaving a half-configured connection.
     */
    fun save(rawUrl: String, rawToken: String): BackendSaveResult {
        val token = rawToken.trim()
        if (rawUrl.isBlank() && token.isEmpty()) {
            prefs.edit().remove(KEY_URL).remove(KEY_TOKEN).apply()
            return BackendSaveResult.Saved(connection)
        }
        if (token.isEmpty()) return BackendSaveResult.MissingToken
        return when (val url = BackendUrl.normalize(rawUrl, allowHttp = BuildConfig.DEBUG)) {
            is BackendUrlResult.Invalid -> BackendSaveResult.InvalidUrl(url.problem)
            is BackendUrlResult.Valid -> {
                prefs.edit().putString(KEY_URL, url.url).putString(KEY_TOKEN, token).apply()
                BackendSaveResult.Saved(connection)
            }
        }
    }

    /** `/health` against the effective endpoint. The callback runs on an OkHttp thread. */
    fun probe(onResult: (Boolean) -> Unit) = probe(connection.url, connection.token, onResult)

    companion object {
        private const val PREFS = "jude_backend"
        private const val KEY_URL = "url"
        private const val KEY_TOKEN = "token"

        /**
         * `/health` for an endpoint that is not saved yet, used by the settings Test action.
         * Results are booleans only: no URL or token reaches a log, toast, or event line.
         */
        fun probe(url: String, token: String, onResult: (Boolean) -> Unit) {
            if (url.isBlank() || token.isBlank()) {
                onResult(false)
                return
            }
            JudeBackend(url, token).probe(onResult)
        }
    }
}
