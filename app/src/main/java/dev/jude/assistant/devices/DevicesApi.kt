package dev.jude.assistant.devices

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendHttp
import java.io.IOException
import java.util.concurrent.Executors
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Parses `GET /devices` into [PairedDevice]. Only the fields the screen shows are read; a token
 * field in a malformed response is ignored rather than stored.
 */
internal object DevicesJson {

    fun parse(raw: String): List<PairedDevice> {
        val root = JSONObject(raw)
        val array = root.optJSONArray("devices") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id").trim()
            if (id.isEmpty()) return@mapNotNull null
            PairedDevice(
                id = id,
                name = item.optString("name").trim().ifEmpty { id },
                createdAt = item.optString("createdAt").trim(),
                lastSeenAt = item.optString("lastSeenAt").trim().ifEmpty { null },
                revokedAt = item.optString("revokedAt").trim().ifEmpty { null },
            )
        }
    }
}

/**
 * Network half of the devices screen. One background thread, like [PairingApi]; callbacks run
 * there and the screen posts to the main thread itself.
 */
object DevicesApi {

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-devices").apply { isDaemon = true }
    }

    fun list(
        connection: BackendConnection,
        callback: (Result<List<PairedDevice>>) -> Unit,
    ) {
        io.execute {
            val client = BackendHttp.client(
                connection,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 8_000,
                callTimeoutMs = 12_000,
            )
            try {
                val request: Request = BackendHttp.request(connection, "/devices").get().build()
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        callback(Result.failure(IOException(listError(response.code, text))))
                        return@execute
                    }
                    val parsed = runCatching { DevicesJson.parse(text) }
                    parsed.fold(
                        onSuccess = { callback(Result.success(it)) },
                        onFailure = {
                            callback(Result.failure(IOException("The laptop sent an unreadable device list.")))
                        },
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

    /** A plain sentence, preferring the backend's own reason when it sent one. */
    internal fun listError(status: Int, body: String): String {
        val reason = runCatching { JSONObject(body).optString("error").trim() }.getOrNull()
        return when (status) {
            401 -> "The laptop rejected this phone's token. Pair again in Connection."
            403 -> reason?.takeIf { it.isNotEmpty() }
                ?: "The laptop refused the device list."
            else -> reason?.takeIf { it.isNotEmpty() }
                ?: "The laptop answered HTTP $status."
        }
    }
}

/**
 * The last successful device count and newest last-seen, kept only so the Settings hub can draw a
 * summary without a network call every time it resumes. The devices screen writes it; nothing else
 * reads the backend for this.
 */
object DevicesSummaryCache {

    private const val PREFS = "jude_devices_summary"
    private const val KEY_COUNT = "count"
    private const val KEY_LAST_SEEN = "last_seen_at"

    fun write(context: Context, devices: List<PairedDevice>) {
        val active = devices.count { it.revokedAt == null }
        val latest = DevicesView.latestSeen(devices) ?: -1L
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit {
                putInt(KEY_COUNT, active)
                putLong(KEY_LAST_SEEN, latest)
            }
    }

    /** Null until the screen has loaded at least once on this phone. */
    fun read(context: Context): Pair<Int, Long?>? {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_COUNT)) return null
        val seen = prefs.getLong(KEY_LAST_SEEN, -1L).takeIf { it > 0L }
        return prefs.getInt(KEY_COUNT, 0) to seen
    }
}
