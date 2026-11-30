package dev.jude.assistant.backend

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.conversation.OutboxScheduler
import dev.jude.assistant.diagnostics.EventLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec


sealed interface BackendSaveResult {
    data class Saved(val connection: BackendConnection) : BackendSaveResult

    data class InvalidUrl(val problem: BackendUrlProblem) : BackendSaveResult

    data object MissingToken : BackendSaveResult
}

/**
 * The single runtime source of truth for the backend endpoint and its pairing.
 *
 * A value saved from Settings > Integrations > Backend connection or the pairing flow in
 * Settings > Connection overrides the build defaults from `local.properties`. The bearer token is
 * encrypted with an AES-GCM key in the Android Keystore; only the IV and ciphertext are stored. If
 * the key is invalidated the pairing is treated as absent and cleared, never stored or used as
 * plaintext. The display fields (device id, server name, device name) and, when TLS is used, the
 * certificate fingerprint live next to it in SharedPreferences.
 *
 * Legacy stores are migrated on first read: the old local `jude_pairing` preferences and remote's
 * plaintext `jude_backend` token both become the encrypted store.
 */
class BackendConfig(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The effective endpoint: saved values first, then [BuildConfig] from the build. */
    val connection: BackendConnection
        get() {
            ensureMigrated()
            val saved = prefs.getString(KEY_URL, null) != null ||
                prefs.getString(KEY_TOKEN, null) != null ||
                prefs.getString(KEY_TOKEN_CIPHER, null) != null
            val fingerprint = PairingLogic.formatFingerprint(prefs.getString(KEY_FINGERPRINT, null))
            return resolveBackendConnection(
                savedUrl = prefs.getString(KEY_URL, null),
                savedToken = readToken(),
                defaultUrl = BuildConfig.BACKEND_URL,
                defaultToken = BuildConfig.BACKEND_TOKEN,
                savedTlsFingerprint = fingerprint,
                saved = saved,
            )
        }

    val isConfigured: Boolean get() = connection.isConfigured

    /** The paired device for the Connection screen, or null when nothing is stored. */
    val pairing: BackendPairingState?
        get() {
            val active = connection
            if (!active.isConfigured) return null
            val saved = prefs.getString(KEY_URL, null) != null ||
                prefs.getString(KEY_TOKEN, null) != null ||
                prefs.getString(KEY_TOKEN_CIPHER, null) != null
            return BackendPairingState(
                baseUrl = active.url,
                deviceId = if (saved) prefs.getString(KEY_DEVICE_ID, "").orEmpty() else "legacy",
                token = active.token,
                tlsFingerprint = active.tlsFingerprint,
                serverName = prefs.getString(KEY_SERVER_NAME, null)
                    .orEmpty()
                    .ifBlank { if (saved) "Jude" else "Jude (build config)" },
                deviceName = prefs.getString(KEY_DEVICE_NAME, null).orEmpty(),
            )
        }

    /**
     * Bumped on every save or clear so long-lived screens can drop stale tokens. Shared by every
     * instance: screens create a throwaway [BackendConfig] just to read it.
     */
    val generation: Int get() = generationCounter

    /**
     * Stores a normalized endpoint from the manual settings screen. Saving two blank fields clears
     * the override so the build default applies again; a URL without a token (or the reverse) is
     * rejected instead of leaving a half-configured connection.
     */
    fun save(rawUrl: String, rawToken: String): BackendSaveResult {
        ensureMigrated()
        val token = rawToken.trim()
        if (rawUrl.isBlank() && token.isEmpty()) {
            clear()
            return BackendSaveResult.Saved(connection)
        }
        if (token.isEmpty()) return BackendSaveResult.MissingToken
        return when (val url = BackendUrl.normalize(rawUrl, allowHttp = BuildConfig.DEBUG)) {
            is BackendUrlResult.Invalid -> BackendSaveResult.InvalidUrl(url.problem)
            is BackendUrlResult.Valid -> {
                val encrypted = encrypt(token) ?: return BackendSaveResult.MissingToken
                val previousUrl = prefs.getString(KEY_URL, null)
                val sameHost = previousUrl != null && previousUrl == url.url
                val editor = prefs.edit()
                    .putString(KEY_URL, url.url)
                    .putString(KEY_TOKEN_CIPHER, encrypted.first)
                    .putString(KEY_TOKEN_IV, encrypted.second)
                    .putBoolean(KEY_MIGRATED, true)
                if (!sameHost) {
                    editor
                        .remove(KEY_FINGERPRINT)
                        .putString(KEY_DEVICE_ID, "")
                        .putString(KEY_SERVER_NAME, "Jude")
                        .putString(KEY_DEVICE_NAME, "This phone")
                }
                editor.apply()
                generationCounter++
                // A pairing can be what unblocks a queue that was waiting with no endpoint.
                OutboxScheduler(appContext).armNext()
                BackendSaveResult.Saved(connection)
            }
        }
    }

    /**
     * Stores a completed pairing, including the display fields and the optional TLS pin.
     * Returns false when the Keystore refused to encrypt; nothing is written in that case.
     */
    fun savePairing(state: BackendPairingState): Boolean {
        val encrypted = encrypt(state.token) ?: return false
        val fingerprint = state.tlsFingerprint?.let {
            PairingLogic.formatFingerprint(it) ?: return false
        }
        prefs.edit()
            .putString(KEY_URL, state.baseUrl)
            .putString(KEY_DEVICE_ID, state.deviceId)
            .putString(KEY_SERVER_NAME, state.serverName)
            .putString(KEY_DEVICE_NAME, state.deviceName)
            .putString(KEY_FINGERPRINT, fingerprint)
            .putString(KEY_TOKEN_CIPHER, encrypted.first)
            .putString(KEY_TOKEN_IV, encrypted.second)
            .remove(KEY_TOKEN)
            .putBoolean(KEY_MIGRATED, true)
            .apply()
        generationCounter++
        OutboxScheduler(appContext).armNext()
        return true
    }

    fun updateFingerprint(fingerprint: String?): Boolean {
        val state = pairing ?: return false
        return savePairing(
            BackendPairingState(
                baseUrl = state.baseUrl,
                deviceId = state.deviceId,
                token = state.token,
                tlsFingerprint = fingerprint,
                serverName = state.serverName,
                deviceName = state.deviceName,
            ),
        )
    }

    fun clear() {
        prefs.edit()
            .clear()
            .putBoolean(KEY_MIGRATED, true)
            .apply()
        generationCounter++
    }

    /** `/health` against the effective endpoint. The callback runs on an OkHttp thread. */
    fun probe(onResult: (Boolean) -> Unit) = probe(connection.url, connection.token, onResult)

    // ------------------------------------------------------------------ storage

    private fun readToken(): String? {
        val cipher = prefs.getString(KEY_TOKEN_CIPHER, null)
        val iv = prefs.getString(KEY_TOKEN_IV, null)
        if (cipher != null && iv != null) {
            val decrypted = decrypt(cipher, iv)
            if (decrypted == null) {
                // Keystore key invalidated or data corrupted: never keep a half-usable pairing.
                EventLog.add("Pairing could not be decrypted; pairing cleared. Pair the phone again.")
                clear()
                return null
            }
            return decrypted
        }
        // A remote-line install stored the token as plaintext. Encrypt it on first read.
        val legacy = prefs.getString(KEY_TOKEN, null) ?: return null
        val encrypted = encrypt(legacy)
        if (encrypted == null) {
            EventLog.add("Could not encrypt the stored backend token; pairing cleared.")
            clear()
            return null
        }
        prefs.edit()
            .putString(KEY_TOKEN_CIPHER, encrypted.first)
            .putString(KEY_TOKEN_IV, encrypted.second)
            .remove(KEY_TOKEN)
            .apply()
        return legacy
    }

    /**
     * Copies a legacy store into this one once. The local line's `jude_pairing` wins over a plain
     * remote-line `jude_backend` token; a debug build's BACKEND_URL/BACKEND_TOKEN is the last
     * fallback, matching the old pairing migration.
     */
    private fun ensureMigrated() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        val legacy = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val legacyUrl = legacy.getString(LEGACY_URL, null)
        val legacyCipher = legacy.getString(LEGACY_TOKEN_CIPHER, null)
        val legacyIv = legacy.getString(LEGACY_TOKEN_IV, null)
        if (!legacyUrl.isNullOrBlank() && legacyCipher != null && legacyIv != null) {
            val token = decrypt(legacyCipher, legacyIv)
            if (token != null) {
                prefs.edit()
                    .putString(KEY_URL, legacyUrl)
                    .putString(KEY_DEVICE_ID, legacy.getString(LEGACY_DEVICE_ID, "").orEmpty())
                    .putString(KEY_SERVER_NAME, legacy.getString(LEGACY_SERVER_NAME, "Jude").orEmpty())
                    .putString(KEY_DEVICE_NAME, legacy.getString(LEGACY_DEVICE_NAME, "").orEmpty())
                    .putString(KEY_FINGERPRINT, legacy.getString(LEGACY_FINGERPRINT, null))
                    .putString(KEY_TOKEN_CIPHER, legacyCipher)
                    .putString(KEY_TOKEN_IV, legacyIv)
                    .putBoolean(KEY_MIGRATED, true)
                    .apply()
                EventLog.add("Migrated the old pairing store into the backend connection")
                return
            }
            EventLog.add("Stored pairing could not be decrypted; pairing cleared. Pair the phone again.")
            prefs.edit().clear().putBoolean(KEY_MIGRATED, true).apply()
            return
        }

        val hasStoredEndpoint = prefs.getString(KEY_URL, null) != null ||
            prefs.getString(KEY_TOKEN, null) != null ||
            prefs.getString(KEY_TOKEN_CIPHER, null) != null
        if (!hasStoredEndpoint &&
            PairingLogic.shouldMigrate(
                BuildConfig.BACKEND_URL,
                BuildConfig.BACKEND_TOKEN,
                null,
                false,
            )
        ) {
            val baseUrl = PairingLogic.normalizeBaseUrl(BuildConfig.BACKEND_URL)
                ?: BuildConfig.BACKEND_URL.trimEnd('/')
            val encrypted = encrypt(BuildConfig.BACKEND_TOKEN)
            if (encrypted != null) {
                prefs.edit()
                    .putString(KEY_URL, baseUrl)
                    .putString(KEY_DEVICE_ID, "legacy")
                    .putString(KEY_SERVER_NAME, "Jude (build config)")
                    .putString(KEY_DEVICE_NAME, "This phone")
                    .putString(KEY_TOKEN_CIPHER, encrypted.first)
                    .putString(KEY_TOKEN_IV, encrypted.second)
                    .putBoolean(KEY_MIGRATED, true)
                    .apply()
                EventLog.add("Migrated BACKEND_URL and BACKEND_TOKEN into the connection store")
            }
            // Do not mark migration done when encryption failed: the build-config token must not
            // be lost because the Keystore was temporarily unavailable. The next call retries.
            return
        }
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    // ------------------------------------------------------------------ crypto

    private fun encrypt(token: String): Pair<String, String>? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val bytes = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(bytes, Base64.NO_WRAP) to
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
    }.onFailure {
        Log.w("JUDE", "connection token encryption failed: ${it.javaClass.simpleName}")
    }.getOrNull()

    private fun decrypt(cipherText: String, iv: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
        )
        String(
            cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)),
            Charsets.UTF_8,
        )
    }.onFailure {
        Log.w("JUDE", "connection token decryption failed: ${it.javaClass.simpleName}")
    }.getOrNull()

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        /** Process-wide, so a screen that builds a fresh [BackendConfig] sees a save elsewhere. */
        @Volatile
        private var generationCounter = 0

        private const val PREFS = "jude_backend"
        private const val KEY_URL = "url"
        private const val KEY_TOKEN = "token"
        private const val KEY_TOKEN_CIPHER = "token_cipher"
        private const val KEY_TOKEN_IV = "token_iv"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_SERVER_NAME = "server_name"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_FINGERPRINT = "tls_fingerprint"
        private const val KEY_MIGRATED = "store_migrated"

        private const val LEGACY_PREFS = "jude_pairing"
        private const val LEGACY_URL = "base_url"
        private const val LEGACY_DEVICE_ID = "device_id"
        private const val LEGACY_SERVER_NAME = "server_name"
        private const val LEGACY_DEVICE_NAME = "device_name"
        private const val LEGACY_FINGERPRINT = "tls_fingerprint"
        private const val LEGACY_TOKEN_CIPHER = "token_cipher"
        private const val LEGACY_TOKEN_IV = "token_iv"

        private const val ALIAS = "jude_pairing_token"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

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
