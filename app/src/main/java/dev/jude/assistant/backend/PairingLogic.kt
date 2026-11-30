package dev.jude.assistant.backend

import java.net.URI
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Pure decisions behind the pairing screen. Kept free of Android and network code so the rules can
 * be tested on the JVM.
 */
object PairingLogic {

    const val DEFAULT_PORT = 8787
    const val PAIRING_ERROR = "Pairing code is invalid or expired."

    /**
     * `host`, `host:port`, `http://host:port`, or `https://host:port` become one canonical URL.
     * A missing port means the backend default, because that is the port Jude always serves.
     */
    fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim()
        val withScheme = when {
            trimmed.isEmpty() -> return null
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "http://$trimmed"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val path = uri.rawPath.orEmpty()
        val valid = (scheme == "http" || scheme == "https") &&
            (path.isEmpty() || path == "/") &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.userInfo == null
        if (!valid) return null
        val port = if (uri.port > 0) uri.port else DEFAULT_PORT
        val hostPart = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return "$scheme://$hostPart:$port"
    }

    /**
     * A host typed without a scheme is tried as plain HTTP first (existing installs), then HTTPS
     * (TLS-enabled backend). An explicit scheme is tried exactly as written.
     */
    fun candidates(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return listOfNotNull(normalizeBaseUrl(trimmed))
        }
        val http = normalizeBaseUrl(trimmed) ?: return emptyList()
        val https = http.replaceFirst("http://", "https://")
        return listOf(http, https)
    }

    /** First run with a debug build config keeps working without the user pairing again. */
    fun shouldMigrate(
        buildUrl: String,
        buildToken: String,
        storedBaseUrl: String?,
        alreadyMigrated: Boolean,
    ): Boolean =
        !alreadyMigrated &&
            storedBaseUrl.isNullOrBlank() &&
            buildUrl.isNotBlank() &&
            buildToken.isNotBlank()

    /** Canonical `AA:BB:...` form, or null when the input is not a SHA-256 hex digest. */
    fun formatFingerprint(raw: String?): String? {
        if (raw == null) return null
        val hex = raw.trim()
            .replace(Regex("(?i)^sha256:"), "")
            .replace(":", "")
            .replace(" ", "")
            .uppercase()
        if (hex.length != 64) return null
        if (hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
        return hex.chunked(2).joinToString(":")
    }

    fun fingerprintsMatch(a: String?, b: String?): Boolean {
        val left = formatFingerprint(a) ?: return false
        val right = formatFingerprint(b) ?: return false
        return left == right
    }

    /** Uniform messages for the code-gated pair route; never mention codes or device names. */
    fun pairErrorMessage(status: Int): String = when (status) {
        400, 401, 403, 404 -> PAIRING_ERROR
        429 -> "Too many pairing attempts. Wait a minute and try again."
        in 500..599 -> "The laptop could not complete pairing (HTTP $status). Check its log."
        else -> "Pairing failed (HTTP $status)."
    }

    fun isCertificateFailure(error: Throwable?): Boolean {
        var current = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is CertificateException || current is SSLPeerUnverifiedException) return true
            val message = current.message.orEmpty()
            if (message.contains("certificate", ignoreCase = true) ||
                message.contains("SSLPeerUnverified", ignoreCase = true) ||
                message.contains("Trust anchor", ignoreCase = true)
            ) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    fun describeTransportError(error: Throwable?): String {
        if (isCertificateFailure(error)) {
            return "The laptop presented a different certificate. Verify it, then choose " +
                "\"Trust new certificate\"."
        }
        val message = error?.message.orEmpty()
        return when {
            message.isBlank() -> "Could not reach the laptop. Check the host and port."
            message.contains("timeout", ignoreCase = true) ||
                message.contains("timed out", ignoreCase = true) ->
                "The laptop did not answer. Check that Jude is running and reachable."
            message.contains("refused", ignoreCase = true) ||
                message.contains("failed to connect", ignoreCase = true) ||
                message.contains("unreachable", ignoreCase = true) ->
                "Could not reach the laptop. Check the host, port, and network."
            else -> "Could not reach the laptop: $message"
        }
    }

    /** Pairing API errors already carry a user-facing sentence; transport errors need mapping. */
    fun pairFailureMessage(error: Throwable?): String {
        val message = error?.message.orEmpty()
        return when {
            message == PAIRING_ERROR -> message
            message.startsWith("Too many ") -> message
            message.startsWith("The laptop ") -> message
            message.startsWith("Enter ") -> message
            message.startsWith("Pairing failed") -> message
            else -> describeTransportError(error)
        }
    }
}
