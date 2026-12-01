package dev.jude.assistant.backend

import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject


/**
 * One place that builds OkHttp clients. When a pairing carries a TLS fingerprint the client pins
 * the leaf certificate: a changed certificate fails the handshake instead of silently trusting a
 * new key. Plain HTTP pairings (and the one-shot pairing request) use ordinary TLS defaults.
 */
object BackendHttp {

    fun client(
        connection: BackendConnection?,
        connectTimeoutMs: Long = 15_000,
        readTimeoutMs: Long = 0,
        writeTimeoutMs: Long = 60_000,
        callTimeoutMs: Long = 0,
        pingIntervalMs: Long = 0,
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(writeTimeoutMs, TimeUnit.MILLISECONDS)
        if (callTimeoutMs > 0) builder.callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        if (pingIntervalMs > 0) builder.pingInterval(pingIntervalMs, TimeUnit.MILLISECONDS)
        PairingLogic.formatFingerprint(connection?.tlsFingerprint)?.let { pin(builder, it) }
        return builder.build()
    }

    /** Used only for `POST /pair`: the pairing code is the bootstrap trust, then the pin is saved. */
    fun trustOnFirstUse(
        connectTimeoutMs: Long = 5_000,
        readTimeoutMs: Long = 10_000,
        callTimeoutMs: Long = 15_000,
    ): OkHttpClient = pinningBuilder { _, _ -> true }
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private fun pin(builder: OkHttpClient.Builder, fingerprint: String) {
        val expected = fingerprintBytes(fingerprint)
            ?: throw IllegalArgumentException("invalid TLS fingerprint")
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("client certificates are not accepted")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("server sent no certificate")
                val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                if (!MessageDigest.isEqual(actual, expected)) {
                    throw CertificateException("server certificate does not match the pinned fingerprint")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trust), null)
        builder.sslSocketFactory(context.socketFactory, trust)
        // The pin is stronger than a hostname check and works for a self-signed LAN/Tailscale host.
        builder.hostnameVerifier(HostnameVerifier { _, _ -> true })
    }

    private fun pinningBuilder(check: (String, Array<out X509Certificate>?) -> Boolean): OkHttpClient.Builder {
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (!check(authType.orEmpty(), chain)) {
                    throw CertificateException("certificate rejected")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trust), null)
        return OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, trust)
            .hostnameVerifier(HostnameVerifier { _, _ -> true })
    }

    private fun fingerprintBytes(fingerprint: String): ByteArray? {
        val hex = PairingLogic.formatFingerprint(fingerprint)?.replace(":", "") ?: return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    fun endpoint(connection: BackendConnection, path: String): String =
        connection.baseUrl.trimEnd('/') + path

    fun request(connection: BackendConnection, path: String): Request.Builder =
        Request.Builder()
            .url(endpoint(connection, path))
            .header("Authorization", "Bearer ${connection.token}")
}

/**
 * Network half of pairing. Runs on one background thread; callbacks are delivered there and the UI
 * posts to the main thread itself.
 */
object PairingApi {

    private val JSON = "application/json".toMediaType()

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-pairing").apply { isDaemon = true }
    }

    fun pair(
        hostInput: String,
        code: String,
        deviceName: String,
        callback: (Result<BackendPairingState>) -> Unit,
    ) {
        io.execute {
            val candidates = PairingLogic.candidates(hostInput)
            if (candidates.isEmpty()) {
                callback(Result.failure(BackendMessageException("Enter the server's host and port.")))
                return@execute
            }
            if (code.isBlank()) {
                callback(Result.failure(BackendMessageException(PairingLogic.PAIRING_ERROR)))
                return@execute
            }
            val client = BackendHttp.trustOnFirstUse()
            var lastError: IOException? = null
            for (baseUrl in candidates) {
                val body = JSONObject()
                    .put("code", code)
                    .put("deviceName", deviceName)
                    .toString()
                    .toRequestBody(JSON)
                val request = Request.Builder()
                    .url("$baseUrl/pair")
                    .post(body)
                    .build()
                try {
                    client.newCall(request).execute().use { response ->
                        val text = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            callback(
                                Result.failure(
                                    BackendMessageException(PairingLogic.pairErrorMessage(response.code)),
                                ),
                            )
                            return@execute
                        }
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        if (json == null) {
                            callback(Result.failure(BackendMessageException("The server sent an unreadable pairing.")))
                            return@execute
                        }
                        val deviceId = json.optString("deviceId").orEmpty()
                        val token = json.optString("token").orEmpty()
                        if (deviceId.isBlank() || token.isBlank()) {
                            callback(Result.failure(BackendMessageException("The server sent an incomplete pairing.")))
                            return@execute
                        }
                        callback(
                            Result.success(
                                BackendPairingState(
                                    baseUrl = baseUrl,
                                    deviceId = deviceId,
                                    token = token,
                                    tlsFingerprint = PairingLogic.formatFingerprint(
                                        json.optString("tlsFingerprint").takeIf { it.isNotBlank() },
                                    ),
                                    serverName = json.optString("serverName")
                                        .takeIf { it.isNotBlank() } ?: "Jude",
                                    deviceName = deviceName,
                                ),
                            ),
                        )
                        return@execute
                    }
                } catch (err: IOException) {
                    lastError = err
                }
            }
            // Transport failures stay raw so the screen describes them exactly once.
            callback(Result.failure(lastError ?: IOException("Pairing failed.")))
        }
    }

    fun test(connection: BackendConnection, callback: (Result<Unit>) -> Unit) {
        io.execute {
            val client = BackendHttp.client(
                connection,
                connectTimeoutMs = 2_500,
                readTimeoutMs = 4_000,
                callTimeoutMs = 6_000,
            )
            try {
                val request = BackendHttp.request(connection, "/health").get().build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        callback(Result.success(Unit))
                    } else {
                        callback(Result.failure(BackendMessageException("The server answered HTTP ${response.code}.")))
                    }
                }
            } catch (
                // The IO callback reports any failure to its caller as Result.failure.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                callback(Result.failure(expected))
            }
        }
    }

    fun rotate(
        state: BackendPairingState,
        callback: (Result<BackendPairingState>) -> Unit,
    ) {
        io.execute {
            val connection = state.connection()
            val client = BackendHttp.client(
                connection,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 8_000,
                callTimeoutMs = 12_000,
            )
            // A pairing migrated from BuildConfig has no device id, so it is promoted to a real
            // device with the bootstrap token it already holds.
            val legacy = state.deviceId.isBlank() || state.deviceId == "legacy"
            val path = if (legacy) "/devices" else "/devices/${state.deviceId}/rotate"
            val body = JSONObject()
                .put("name", state.deviceName.ifBlank { "Android phone" })
                .toString()
                .toRequestBody(JSON)
            try {
                val request = BackendHttp.request(connection, path).post(body).build()
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        callback(Result.failure(BackendMessageException("Token rotation failed (HTTP ${response.code}).")))
                        return@execute
                    }
                    val json = JSONObject(text)
                    val deviceId = json.optString("deviceId").orEmpty()
                    val token = json.optString("token").orEmpty()
                    if (deviceId.isBlank() || token.isBlank()) {
                        callback(Result.failure(BackendMessageException("The server sent an incomplete rotation.")))
                        return@execute
                    }
                    callback(
                        Result.success(
                            BackendPairingState(
                                baseUrl = state.baseUrl,
                                deviceId = deviceId,
                                token = token,
                                tlsFingerprint = state.tlsFingerprint,
                                serverName = state.serverName,
                                deviceName = state.deviceName,
                            ),
                        ),
                    )
                }
            } catch (
                // The IO callback reports any failure to its caller as Result.failure.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                callback(Result.failure(expected))
            }
        }
    }

    /** Reads the public certificate digest after the user explicitly trusts a new certificate. */
    fun fetchFingerprint(baseUrl: String, callback: (Result<String>) -> Unit) {
        io.execute {
            val client = BackendHttp.trustOnFirstUse()
            try {
                val request = Request.Builder().url("${baseUrl.trimEnd('/')}/tls/fingerprint").get().build()
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        callback(Result.failure(BackendMessageException("TLS is not enabled on the server.")))
                        return@execute
                    }
                    val raw = runCatching { JSONObject(text).optString("fingerprint") }.getOrNull()
                    val fingerprint = PairingLogic.formatFingerprint(raw)
                    if (fingerprint == null) {
                        callback(Result.failure(BackendMessageException("The server sent no certificate fingerprint.")))
                    } else {
                        callback(Result.success(fingerprint))
                    }
                }
            } catch (
                // The IO callback reports any failure to its caller as Result.failure.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                callback(Result.failure(expected))
            }
        }
    }
}
