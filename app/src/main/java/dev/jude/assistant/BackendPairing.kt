package dev.jude.assistant

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Everything needed for one HTTP call. Deliberately not a data class so an accidental log or crash
 * report cannot print [token].
 */
class BackendConnection(
    val baseUrl: String,
    val token: String,
    val tlsFingerprint: String?,
) {
    override fun toString(): String =
        "BackendConnection(baseUrl=$baseUrl, pinned=${tlsFingerprint != null})"
}

/** The persisted pairing, including display fields. */
class BackendPairingState(
    val baseUrl: String,
    val deviceId: String,
    val token: String,
    val tlsFingerprint: String?,
    val serverName: String,
    val deviceName: String,
) {
    fun connection(): BackendConnection = BackendConnection(baseUrl, token, tlsFingerprint)

    override fun toString(): String =
        "BackendPairingState(baseUrl=$baseUrl, deviceId=$deviceId, server=$serverName)"
}

/**
 * The phone's pairing with the laptop backend.
 *
 * The base URL, ids, names, and (when TLS is used) the certificate fingerprint live in
 * SharedPreferences. The bearer token is encrypted with an AES-GCM key in the Android Keystore;
 * only the IV and ciphertext are stored. If the key is invalidated the pairing is cleared and the
 * user is asked to pair again rather than falling back to a plaintext token.
 *
 * BuildConfig BACKEND_URL/BACKEND_TOKEN are a compile-time default only: on first run they are
 * migrated into this store so an existing debug install keeps working.
 */
object BackendPairing {
    private const val PREFS = "jude_pairing"
    private const val KEY_URL = "base_url"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_SERVER_NAME = "server_name"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_FINGERPRINT = "tls_fingerprint"
    private const val KEY_TOKEN_CIPHER = "token_cipher"
    private const val KEY_TOKEN_IV = "token_iv"
    private const val KEY_MIGRATED = "build_config_migrated"

    private const val ALIAS = "jude_pairing_token"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val lock = Any()

    @Volatile
    private var cached: BackendPairingState? = null

    @Volatile
    private var loaded = false

    /** Bumped on every save or clear so long-lived screens can drop stale tokens. */
    @Volatile
    var generation: Int = 0
        private set

    fun connection(context: Context): BackendConnection? = current(context)?.connection()

    fun isPaired(context: Context): Boolean = current(context) != null

    fun current(context: Context): BackendPairingState? {
        val app = context.applicationContext
        synchronized(lock) {
            ensureMigrated(app)
            if (loaded) return cached
            val prefs = prefs(app)
            val url = prefs.getString(KEY_URL, null)
            val cipher = prefs.getString(KEY_TOKEN_CIPHER, null)
            val iv = prefs.getString(KEY_TOKEN_IV, null)
            if (url.isNullOrBlank() || cipher == null || iv == null) {
                cached = null
                loaded = true
                return null
            }
            val token = decrypt(cipher, iv)
            if (token == null) {
                // Keystore key invalidated or data corrupted: never keep a half-usable pairing.
                EventLog.add("Pairing could not be decrypted; pairing cleared. Pair the phone again.")
                clearLocked(prefs)
                return null
            }
            val rawFingerprint = prefs.getString(KEY_FINGERPRINT, null)
            val fingerprint = if (rawFingerprint.isNullOrBlank()) {
                null
            } else {
                PairingLogic.formatFingerprint(rawFingerprint)
                    ?: run {
                        EventLog.add("Stored TLS fingerprint was invalid; pairing cleared.")
                        clearLocked(prefs)
                        return null
                    }
            }
            cached = BackendPairingState(
                baseUrl = url,
                deviceId = prefs.getString(KEY_DEVICE_ID, "").orEmpty(),
                token = token,
                tlsFingerprint = fingerprint,
                serverName = prefs.getString(KEY_SERVER_NAME, "Jude").orEmpty().ifBlank { "Jude" },
                deviceName = prefs.getString(KEY_DEVICE_NAME, "").orEmpty(),
            )
            loaded = true
            return cached
        }
    }

    /** Returns false when the Keystore refused to encrypt; nothing is written in that case. */
    fun save(context: Context, state: BackendPairingState): Boolean {
        val app = context.applicationContext
        synchronized(lock) {
            val prefs = prefs(app)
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
                .putBoolean(KEY_MIGRATED, true)
                .apply()
            cached = BackendPairingState(
                baseUrl = state.baseUrl,
                deviceId = state.deviceId,
                token = state.token,
                tlsFingerprint = fingerprint,
                serverName = state.serverName,
                deviceName = state.deviceName,
            )
            loaded = true
            generation++
            return true
        }
    }

    fun updateFingerprint(context: Context, fingerprint: String?): Boolean {
        val app = context.applicationContext
        synchronized(lock) {
            val state = current(app) ?: return false
            return save(
                app,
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
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            clearLocked(prefs(app))
        }
    }

    private fun clearLocked(prefs: SharedPreferences) {
        prefs.edit()
            .clear()
            .putBoolean(KEY_MIGRATED, true)
            .apply()
        cached = null
        loaded = true
        generation++
    }

    private fun ensureMigrated(context: Context) {
        val prefs = prefs(context)
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        val buildUrl = BuildConfig.BACKEND_URL
        val buildToken = BuildConfig.BACKEND_TOKEN
        if (PairingLogic.shouldMigrate(buildUrl, buildToken, prefs.getString(KEY_URL, null), false)) {
            val baseUrl = PairingLogic.normalizeBaseUrl(buildUrl) ?: buildUrl.trimEnd('/')
            val encrypted = encrypt(buildToken)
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
                generation++
                EventLog.add("Migrated BACKEND_URL and BACKEND_TOKEN into the pairing store")
            }
            // Do not mark migration done when encryption failed: the build-config token must not
            // be lost because the Keystore was temporarily unavailable. The next call retries.
            return
        }
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ crypto

    private fun encrypt(token: String): Pair<String, String>? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val bytes = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(bytes, Base64.NO_WRAP) to
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
    }.onFailure {
        Log.w("JUDE", "pairing token encryption failed: ${it.javaClass.simpleName}")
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
        Log.w("JUDE", "pairing token decryption failed: ${it.javaClass.simpleName}")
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
}
