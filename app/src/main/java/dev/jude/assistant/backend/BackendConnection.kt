package dev.jude.assistant.backend

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where the effective backend endpoint came from. */
enum class BackendSource { DEFAULT, SAVED }

/** An effective backend endpoint plus the source that supplied it. */
data class BackendConnection(
    val url: String,
    val token: String,
    val source: BackendSource,
    /** SHA-256 leaf-certificate pin in `AA:BB:…` form, or null for a plain/ordinary TLS host. */
    val tlsFingerprint: String? = null,
) {
    val isConfigured: Boolean get() = url.isNotBlank() && token.isNotBlank()

    /** The URL in the wording the pairing and HTTP helpers use. */
    val baseUrl: String get() = url
}

/**
 * Resolves the connection without touching Android, so [BackendConfigTest] covers the rules.
 *
 * A saved endpoint wins even when blank: the user clearing it means "unconfigured", not
 * "silently fall back to the build default". [savedUrl] and [savedToken] are null only when the
 * user never saved an override.
 */
fun resolveBackendConnection(
    savedUrl: String?,
    savedToken: String?,
    defaultUrl: String,
    defaultToken: String,
    savedTlsFingerprint: String? = null,
    saved: Boolean = savedUrl != null || savedToken != null,
): BackendConnection {
    return BackendConnection(
        url = (if (saved) savedUrl else defaultUrl).orEmpty().trim().trimEnd('/'),
        token = (if (saved) savedToken else defaultToken).orEmpty().trim(),
        source = if (saved) BackendSource.SAVED else BackendSource.DEFAULT,
        tlsFingerprint = if (saved) savedTlsFingerprint else null,
    )
}

enum class BackendUrlProblem { BLANK, MALFORMED, INSECURE }

sealed interface BackendUrlResult {
    data class Valid(val url: String) : BackendUrlResult

    data class Invalid(val problem: BackendUrlProblem) : BackendUrlResult
}

/**
 * URL rules shared by the settings screen and the config store. Pure, so the unit tests run
 * without Android. A base URL carries no credentials, query, or fragment; cleartext is accepted
 * only where the caller allows it (debug builds, whose manifest also enables it).
 */
object BackendUrl {

    fun normalize(raw: String, allowHttp: Boolean): BackendUrlResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return BackendUrlResult.Invalid(BackendUrlProblem.BLANK)
        val parsed = trimmed.toHttpUrlOrNull()
            ?: return BackendUrlResult.Invalid(BackendUrlProblem.MALFORMED)
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return BackendUrlResult.Invalid(BackendUrlProblem.MALFORMED)
        }
        if (parsed.query != null || parsed.fragment != null) {
            return BackendUrlResult.Invalid(BackendUrlProblem.MALFORMED)
        }
        if (parsed.scheme == "http" && !allowHttp) {
            return BackendUrlResult.Invalid(BackendUrlProblem.INSECURE)
        }
        return BackendUrlResult.Valid(parsed.toString().trimEnd('/'))
    }
}
