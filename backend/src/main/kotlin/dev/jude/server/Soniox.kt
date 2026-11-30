package dev.jude.server

import dev.jude.contracts.SonioxKeyResponse
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration

class SonioxException(message: String, val upstreamStatus: Int? = null) : Exception(message)

/** The one throw site for mint failures, so `mint` reads as a sequence of checks. */
private fun sonioxFail(message: String, upstreamStatus: Int? = null): Nothing =
    throw SonioxException(message, upstreamStatus)

/**
 * Mints single-use Soniox keys so the phone never holds the long-lived one. Every minted key is
 * 60-second single-use with a 300-second session cap; the long-lived key is read from the environment
 * first, then the git-ignored local.properties.
 */
class SonioxKeys(
    private val config: ServerConfig,
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
) {
    private val log = LoggerFactory.getLogger(SonioxKeys::class.java)

    fun longLivedKey(): String? {
        System.getenv("SONIOX_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val file = config.localProperties ?: return null
        if (!Files.isRegularFile(file)) return null
        return runCatching { parseProperty(Files.readString(file), "soniox.apiKey") }.getOrNull()
    }

    suspend fun mint(usageType: String, clientRef: String?): SonioxKeyResponse {
        require(usageType == "tts" || usageType == "stt") { "usageType must be \"stt\" or \"tts\"" }
        val usage = if (usageType == "tts") "tts_rt" else "transcribe_websocket"
        val key = longLivedKey()
            ?: sonioxFail("no long-lived Soniox key configured (SONIOX_API_KEY or local.properties)")
        val body = buildJsonObject {
            put("usage_type", usage)
            put("expires_in_seconds", 60)
            put("single_use", true)
            put("max_session_duration_seconds", 300)
            clientRef?.takeIf { it.isNotBlank() }?.let { put("client_reference_id", it.take(200)) }
        }
        val request = HttpRequest.newBuilder(URI.create("https://api.soniox.com/v1/auth/temporary-api-key"))
            .timeout(Duration.ofSeconds(20))
            .header("authorization", "Bearer $key")
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        val response = try {
            http.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (
            // The external Soniox call fails through DNS, TLS, HTTP, or a timeout.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            sonioxFail("could not reach Soniox: ${err.message}")
        }
        if (response.statusCode() !in 200..299) {
            sonioxFail(
                "Soniox ${response.statusCode()}: ${response.body().take(300)}",
                upstreamStatus = response.statusCode(),
            )
        }
        val json = runCatching {
            dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(response.body())
        }.getOrElse { sonioxFail("Soniox returned unreadable JSON") }
        val apiKey = (json["api_key"] as? kotlinx.serialization.json.JsonPrimitive)
            ?.content
            ?.takeIf { it.isNotBlank() }
            ?: sonioxFail("Soniox response had no api_key")
        val expires: JsonElement? = json["expires_at"]
        log.info("minted Soniox key usage={}", usage)
        return SonioxKeyResponse(apiKey = apiKey, expiresAt = expires, usageType = usage)
    }

    companion object {
        /** Reads `key=value` tolerating whitespace and comments, matching what the Node backend did. */
        fun parseProperty(text: String, name: String): String? {
            val pattern = Regex("^\\s*${Regex.escape(name)}\\s*=\\s*(.+)$")
            return text.lineSequence()
                .mapNotNull { pattern.find(it)?.groupValues?.get(1)?.trim() }
                .firstOrNull { it.isNotEmpty() }
        }
    }
}
