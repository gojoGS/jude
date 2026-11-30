package dev.jude.assistant.backend

import android.content.Context
import java.io.IOException
import java.util.concurrent.Executors
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * `/backup/export` and `/backup/restore`. The zip is assembled on the phone, so the backend only
 * sees the `backend.json` object. Callbacks run on one background thread; the UI posts itself.
 */
object BackupApi {

    private val JSON = "application/json".toMediaType()

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-backup").apply { isDaemon = true }
    }

    private fun client(connection: BackendConnection) = BackendHttp.client(
        connection,
        connectTimeoutMs = 10_000,
        readTimeoutMs = 30_000,
        writeTimeoutMs = 60_000,
        callTimeoutMs = 60_000,
    )

    fun export(context: Context, callback: (Result<String>) -> Unit) {
        val connection = BackendConfig(context).connection.takeIf { it.isConfigured }
        if (connection == null) {
            callback(Result.failure(IllegalStateException("Not paired. Open Settings -> Connection.")))
            return
        }
        io.execute { callback(runCatching { exportBlocking(connection) }) }
    }

    /** Synchronous fetch for the weekly runner, which already runs on its own worker thread. */
    fun exportBlocking(connection: BackendConnection): String {
        val request = BackendHttp.request(connection, "/backup/export").get().build()
        return executeForBody(connection, request)
    }

    fun restore(
        context: Context,
        mode: String,
        backendJson: String,
        callback: (Result<String>) -> Unit,
    ) {
        val connection = BackendConfig(context).connection.takeIf { it.isConfigured }
        if (connection == null) {
            callback(Result.failure(IllegalStateException("Not paired. Open Settings -> Connection.")))
            return
        }
        io.execute {
            callback(
                runCatching {
                    val request = BackendHttp.request(
                        connection,
                        "/backup/restore?mode=$mode",
                    )
                        .post(backendJson.toRequestBody(JSON))
                        .build()
                    executeForBody(connection, request)
                },
            )
        }
    }

    private fun executeForBody(connection: BackendConnection, request: okhttp3.Request): String {
        client(connection).newCall(request).execute().use { response ->
            val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(body).optString("error") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "backend HTTP ${response.code}"
                throw IOException(message)
            }
            return body
        }
    }
}
