package dev.jude.assistant.backend

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import androidx.core.net.toUri
import dev.jude.assistant.BuildConfig
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** A user-readable Spotify auth failure. Tokens are never included in these messages. */
class SpotifyAuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Spotify Authorization Code with PKCE.
 *
 * The client id comes from `spotify.clientId` in local.properties (BuildConfig). Access and refresh
 * tokens live in AES-GCM ciphertext under the Android Keystore key, never in plain preferences and
 * never in logs. A missing client id is a supported state: the Spotify tools then only open the
 * installed app's search screen.
 */
object SpotifyAuth {

    const val REDIRECT_URI = "jude://spotify-callback"

    private const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
    private const val TOKEN_URL = "https://accounts.spotify.com/api/token"
    private const val KEY_ACCESS = "access_token"
    private const val KEY_REFRESH = "refresh_token"
    private const val KEY_EXPIRES = "expires_at"
    private const val KEY_SCOPE = "scope"
    private const val KEY_PENDING_STATE = "pending_state"
    private const val KEY_PENDING_VERIFIER = "pending_verifier"

    private val SCOPES = listOf(
        "user-read-playback-state",
        "user-modify-playback-state",
        "user-read-currently-playing",
    )

    private const val PKCE_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    private val random = SecureRandom()
    private val lock = Any()

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    fun configured(): Boolean = BuildConfig.SPOTIFY_CLIENT_ID.trim().isNotEmpty()

    fun isConnected(context: Context): Boolean = SpotifyTokenStore(context).hasSession()

    const val NOT_CONFIGURED_MESSAGE =
        "Spotify is not configured: add spotify.clientId to local.properties and rebuild Jude."

    const val NOT_CONNECTED_MESSAGE =
        "Spotify is not connected: open Jude, More, Settings, Integrations, and tap Connect Spotify."

    /** Opens the Spotify consent page. The redirect returns to [SpotifyCallbackActivity]. */
    @Throws(SpotifyAuthException::class)
    fun authIntent(context: Context): Intent {
        if (!configured()) throw SpotifyAuthException(NOT_CONFIGURED_MESSAGE)
        val verifier = randomToken(64)
        val state = randomToken(32)
        val store = SpotifyTokenStore(context)
        store.put(KEY_PENDING_VERIFIER, verifier)
        store.put(KEY_PENDING_STATE, state)

        val url = AUTHORIZE_URL.toUri().buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID.trim())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", codeChallenge(verifier))
            .build()
        return Intent(Intent.ACTION_VIEW, url)
    }

    /**
     * Validate the callback state and exchange the authorization code. Throws on any failure so the
     * callback screen can show a short reason; the pending verifier is consumed in every case.
     */
    @Throws(SpotifyAuthException::class)
    fun completeAuth(context: Context, code: String, state: String) {
        requireAuthorizationCode(code, state)
        val store = SpotifyTokenStore(context)
        val expectedState = store.get(KEY_PENDING_STATE)
        val verifier = store.get(KEY_PENDING_VERIFIER)
        try {
            if (verifier.isNullOrBlank() || expectedState.isNullOrBlank()) {
                throw SpotifyAuthException("Start the Spotify connection again from Settings, Integrations.")
            }
            if (!constantTimeEquals(expectedState, state)) {
                throw SpotifyAuthException("Spotify sign-in state did not match. Try connecting again.")
            }
            val body = FormBody.Builder()
                .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID.trim())
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", REDIRECT_URI)
                .add("code_verifier", verifier)
                .build()
            tokenRequest(store, body, refreshing = false)
        } finally {
            store.remove(KEY_PENDING_STATE)
            store.remove(KEY_PENDING_VERIFIER)
        }
    }

    private fun requireAuthorizationCode(code: String, state: String) {
        if (code.isBlank() || state.isBlank()) {
            throw SpotifyAuthException("Spotify did not return an authorization code.")
        }
    }

    /** Removes the session. The next Connect starts a fresh PKCE flow. */
    fun disconnect(context: Context) {
        SpotifyTokenStore(context).clear()
    }

    /**
     * App-start housekeeping: if the stored access token is already expired, refresh it off the
     * main thread. A failure is silent here; the next Spotify tool reports it precisely.
     */
    fun warmUp(context: Context) {
        if (!configured() || !isConnected(context)) return
        val appContext = context.applicationContext
        Thread {
            runCatching { accessToken(appContext) }
        }.start()
    }

    /** A usable access token, refreshing first when it is expired or about to expire. */
    @Throws(SpotifyAuthException::class)
    fun accessToken(context: Context): String {
        val store = SpotifyTokenStore(context)
        val access = store.get(KEY_ACCESS)
        val expiresAt = store.get(KEY_EXPIRES)?.toLongOrNull() ?: 0L
        if (!access.isNullOrEmpty() && System.currentTimeMillis() < expiresAt - 60_000L) {
            return access
        }
        return refresh(store, force = false)
    }

    /** One forced refresh, used after a 401 from the Web API. */
    @Throws(SpotifyAuthException::class)
    fun forceRefresh(context: Context): String {
        val store = SpotifyTokenStore(context)
        return refresh(store, force = true)
    }

    /** Called when Spotify rejects a freshly refreshed token; the session cannot be recovered. */
    fun clearSession(context: Context) {
        SpotifyTokenStore(context).clear()
    }

    @Throws(SpotifyAuthException::class)
    private fun refresh(store: SpotifyTokenStore, force: Boolean): String =
        synchronized(lock) {
            if (!force) {
                val current = store.get(KEY_ACCESS)
                val expiresAt = store.get(KEY_EXPIRES)?.toLongOrNull() ?: 0L
                if (!current.isNullOrEmpty() && System.currentTimeMillis() < expiresAt - 60_000L) {
                    return current
                }
            }
            val refreshToken = store.get(KEY_REFRESH)
                ?: throw SpotifyAuthException(NOT_CONNECTED_MESSAGE)
            val body = FormBody.Builder()
                .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID.trim())
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .build()
            tokenRequest(store, body, refreshing = true)
        }

    @Throws(SpotifyAuthException::class)
    private fun tokenRequest(
        store: SpotifyTokenStore,
        body: FormBody,
        refreshing: Boolean,
    ): String {
        val request = Request.Builder().url(TOKEN_URL).post(body).build()
        val (httpCode, responseText) = execute(request)
        val json = runCatching { JSONObject(responseText) }.getOrNull()
        if (httpCode !in 200..299 || json == null) {
            val error = json?.optString("error").orEmpty()
            if (error == "invalid_grant" || error == "invalid_client") store.clear()
            throw SpotifyAuthException(tokenFailure(httpCode, json, refreshing))
        }
        val access = json.optString("access_token")
        val newRefresh = json.optString("refresh_token")
            .ifBlank { store.get(KEY_REFRESH).orEmpty() }
        if (access.isBlank() || newRefresh.isBlank()) {
            throw SpotifyAuthException(
                if (access.isBlank()) {
                    "Spotify returned no access token."
                } else {
                    "Spotify returned no refresh token."
                },
            )
        }
        val expiresIn = json.optLong("expires_in", 3600L).coerceAtLeast(60L)
        store.put(KEY_ACCESS, access)
        store.put(KEY_REFRESH, newRefresh)
        store.put(KEY_EXPIRES, (System.currentTimeMillis() + expiresIn * 1000L).toString())
        store.put(KEY_SCOPE, json.optString("scope"))
        return access
    }

    /** Runs one token call; an unreachable host is the only failure folded in here. */
    private fun execute(request: Request): Pair<Int, String> = try {
        client.newCall(request).execute().use { response ->
            response.code to response.body?.string().orEmpty()
        }
    } catch (failure: IOException) {
        throw SpotifyAuthException(
            "Could not reach Spotify: ${failure.javaClass.simpleName}.",
            failure,
        )
    }

    private fun tokenFailure(httpCode: Int, json: JSONObject?, refreshing: Boolean): String {
        val error = json?.optString("error").orEmpty()
        if (error == "invalid_grant" || error == "invalid_client") {
            return if (refreshing) {
                "Spotify sign-in expired. Open Settings, Integrations, and tap Connect Spotify."
            } else {
                "Spotify rejected the sign-in. Check the client ID and redirect URI, then try again."
            }
        }
        val description = json?.optString("error_description").orEmpty()
        val reason = description.ifBlank { error }.ifBlank { "HTTP $httpCode" }
        return "Spotify sign-in failed: ${reason.take(160)}"
    }

    private fun randomToken(length: Int): String {
        val bytes = ByteArray(length)
        random.nextBytes(bytes)
        return buildString(length) {
            for (b in bytes) append(PKCE_CHARS[(b.toInt() and 0x7F) % PKCE_CHARS.length])
        }
    }

    private fun codeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(
            digest,
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING,
        )
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }
}

/**
 * Small encrypted string store. Each value is `base64(iv + AES-GCM ciphertext)`; the AES-256 key
 * never leaves the Android Keystore. A lost key (backup restore, lock-screen change) simply looks
 * like a disconnected account.
 */
private class SpotifyTokenStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("jude_spotify_session", Context.MODE_PRIVATE)

    fun hasSession(): Boolean = get(KEY_ACCESS) != null || get(KEY_REFRESH) != null

    fun get(name: String): String? {
        val raw = prefs.getString(name, null) ?: return null
        return try {
            val packed = Base64.decode(raw, Base64.NO_WRAP)
            if (packed.size <= IV_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, packed, 0, IV_BYTES),
            )
            String(cipher.doFinal(packed, IV_BYTES, packed.size - IV_BYTES), Charsets.UTF_8)
        } catch (
            // Keystore, cipher, and Base64 failures all mean "no usable session".
            @Suppress("TooGenericExceptionCaught", "SwallowedException") ignored: Exception,
        ) {
            null
        }
    }

    fun put(name: String, value: String) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val packed = cipher.iv + ciphertext
            prefs.edit {
                putString(name, Base64.encodeToString(packed, Base64.NO_WRAP))
            }
        } catch (
            // Keystore, cipher, and Base64 failures all mean "no usable session".
            @Suppress("TooGenericExceptionCaught", "SwallowedException") ignored: Exception,
        ) {
            // No encrypted storage means no usable session; fail closed instead of storing plaintext.
            prefs.edit { remove(name) }
        }
    }

    fun remove(name: String) {
        prefs.edit { remove(name) }
    }

    fun clear() {
        prefs.edit { clear() }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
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
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "jude_spotify_session_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
    }
}
