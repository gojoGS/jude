package dev.jude.server

import dev.jude.contracts.AttachmentLimits
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale

class RemoteFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One file fetched from a URL, with the name and MIME type the source advertised. */
data class RemoteFile(
    val bytes: ByteArray,
    val name: String,
    val mime: String,
)

/**
 * Fetches one file from an http(s) URL for `file_save`.
 *
 * The Google Workspace MCP sidecar serves Gmail attachments from a localhost URL, so the backend
 * fetches them instead of the phone. Redirects stay off: a redirect can point at a different host
 * and turn a download into an unintended request. The response is bounded before it reaches the
 * attachment store.
 */
object RemoteFiles {
    private const val MAX_BYTES: Long = AttachmentLimits.MAX_BYTES
    private val CLIENT: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    fun fetch(rawUrl: String): RemoteFile {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
            ?: fail("The download URL is not valid.")
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            fail("Only http and https download URLs can be saved.")
        }
        if (uri.host.isNullOrBlank()) fail("The download URL has no host.")
        if (!uri.userInfo.isNullOrBlank()) fail("The download URL must not contain credentials.")
        val request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(30))
            .header("Accept", "*/*")
            .GET()
            .build()
        val response = try {
            CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream())
        } catch (err: IOException) {
            fail("Could not reach the download URL: ${err.message}", err)
        } catch (err: InterruptedException) {
            Thread.currentThread().interrupt()
            fail("The download was interrupted.", err)
        }
        response.body().use { body ->
            if (response.statusCode() !in 200..299) {
                fail("The download failed (HTTP ${response.statusCode()}).")
            }
            val declared = response.headers().firstValueAsLong("Content-Length").orElse(-1L)
            val bytes = readBounded(body, declared)
            val mime = response.headers().firstValue("Content-Type").orElse("")
                .substringBefore(';')
                .trim()
            return RemoteFile(bytes = bytes, name = fileName(response, uri), mime = mime)
        }
    }

    private fun readBounded(input: InputStream, declared: Long): ByteArray {
        if (declared > MAX_BYTES) tooLarge()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size().toLong() + read > MAX_BYTES) tooLarge()
            out.write(buffer, 0, read)
        }
        if (out.size() == 0) fail("The downloaded file is empty.")
        return out.toByteArray()
    }

    private fun tooLarge(): Nothing =
        fail("The file is too large (max ${MAX_BYTES / (1024 * 1024)} MB).")

    private fun fail(message: String, cause: Throwable? = null): Nothing =
        throw RemoteFileException(message, cause)

    /** `Content-Disposition` wins; the URL's last path segment is the fallback. */
    private fun fileName(response: HttpResponse<*>, uri: URI): String {
        val disposition = response.headers().firstValue("Content-Disposition").orElse("")
        val encoded = Regex("filename\\*\\s*=\\s*UTF-8''([^;]+)", RegexOption.IGNORE_CASE)
            .find(disposition)
            ?.groupValues
            ?.get(1)
            ?.let { runCatching { URLDecoder.decode(it.trim(), StandardCharsets.UTF_8.name()) }.getOrNull() }
        val quoted = Regex("filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(disposition)
            ?.groupValues
            ?.get(1)
        val bare = Regex("filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE)
            .find(disposition)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.trim('"')
        return safeName(encoded ?: quoted ?: bare ?: uri.path.substringAfterLast('/'))
    }

    private fun safeName(raw: String): String {
        val base = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "_")
            .trim()
            .take(120)
        return base.ifEmpty { "attachment" }
    }
}
