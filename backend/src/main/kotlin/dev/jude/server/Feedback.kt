package dev.jude.server

import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

/**
 * Feedback filing: validate against the same rules the schema advertises, add device context, ask the
 * user on the phone, then create the GitHub issue. The token never leaves this process.
 */
class FeedbackService(
    private val repo: String,
    private val token: String?,
    private val device: DeviceChannel,
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build(),
    private val now: () -> Instant = { Instant.now() },
) {
    private val log = LoggerFactory.getLogger(FeedbackService::class.java)

    /**
     * Ask [deviceId]'s phone and file the issue only when that phone allows it. [conversationId] is
     * filled in by the backend from the running turn, never by the model, and travels with the
     * report so the filed issue can be traced back to the thread that produced it.
     */
    suspend fun fileIssue(deviceId: String, conversationId: String?, args: JsonObject): ToolOutcome {
        val issue = try {
            parseIssue(args)
        } catch (invalid: Invalid) {
            return ToolOutcome(false, invalid.message ?: "invalid feedback arguments")
        }
        if (!REPO_PATTERN.matches(repo)) {
            return ToolOutcome(false, "Feedback repository is not configured. Set feedbackRepo in config/config.json.")
        }
        val key = token?.takeIf { it.isNotBlank() }
            ?: return ToolOutcome(
                false,
                "GitHub feedback is not configured. Set GITHUB_TOKEN or githubToken in config/config.json.",
            )

        val deviceContext = collectDeviceContext(deviceId)
        val body = renderIssueBody(issue, deviceContext, now(), conversationId)
        if (body.length > MAX_ISSUE_BODY) {
            return ToolOutcome(false, "The composed issue body is too long (${body.length} characters).")
        }

        val prompt = confirmationPrompt(issue)
        val approval = device.call(deviceId, "request_confirmation", prompt)
        if (!approval.ok) {
            return ToolOutcome(
                ok = false,
                message = "Could not ask for confirmation: " +
                    approval.message.ifBlank { "the phone did not answer." },
                data = buildJsonObject {
                    put("failed", true)
                    put("title", issue.title)
                    put("kind", issue.kind.wire)
                    conversationId?.let { put("conversationId", it) }
                },
            )
        }
        val data = approval.data as? JsonObject
        val allowed = data?.get("allowed")
            ?.let { it as? JsonPrimitive }
            ?.content == "true"
        if (!allowed) {
            // A timeout or a closed screen leaves `declined` false; only a real Cancel is one.
            val declined = data?.get("declined")
                ?.let { it as? JsonPrimitive }
                ?.content == "true"
            return ToolOutcome(
                ok = false,
                message = if (declined) {
                    "The user did not allow filing the ${issue.kind.label}. Nothing was sent."
                } else {
                    "The confirmation was not answered, so the ${issue.kind.label} was not filed."
                },
                data = buildJsonObject {
                    put("declined", declined)
                    put("title", issue.title)
                    put("kind", issue.kind.wire)
                    conversationId?.let { put("conversationId", it) }
                },
            )
        }

        return createIssue(issue, body, key, conversationId)
    }

    private suspend fun collectDeviceContext(deviceId: String): JsonObject {
        val status = runCatching { device.call(deviceId, "device_status", buildJsonObject { }) }.getOrNull()
        val data = status?.data as? JsonObject ?: return JsonObject(emptyMap())
        val keys = listOf("device", "androidVersion", "sdkInt", "appVersion", "appVersionCode", "locale")
        return JsonObject(buildMap { keys.forEach { key -> data[key]?.let { put(key, it) } } })
    }

    private fun createIssue(issue: Issue, body: String, key: String, conversationId: String?): ToolOutcome {
        var posted = postIssue(issue.title, body, issue.kind.labels, key)
        // A repo without the default labels must still accept the report.
        if (!posted.ok && posted.status == 422 && posted.message.contains("label", ignoreCase = true)) {
            posted = postIssue(issue.title, body, emptyList(), key)
        }
        if (!posted.ok) {
            val detail = posted.message.takeIf { it.isNotEmpty() }?.let { ": $it" } ?: "."
            return ToolOutcome(false, "GitHub rejected the issue (HTTP ${posted.status})$detail")
        }
        val json = posted.json
        val number = json?.get("number")?.jsonPrimitive?.content
        val url = json?.get("html_url")?.jsonPrimitive?.content
        val message = if (number != null) "Filed ${issue.kind.label} #$number." else "Filed ${issue.kind.label}."
        return ToolOutcome(
            ok = true,
            message = message,
            data = buildJsonObject {
                put("number", number?.toIntOrNull())
                put("url", url)
                put("repo", repo)
                put("kind", issue.kind.wire)
                put("title", issue.title)
                conversationId?.let { put("conversationId", it) }
            },
        )
    }

    private class Posted(val ok: Boolean, val status: Int, val json: JsonObject?, val message: String)

    private fun postIssue(title: String, body: String, labels: List<String>, key: String): Posted {
        val payload = buildJsonObject {
            put("title", title)
            put("body", body)
            if (labels.isNotEmpty()) {
                put("labels", kotlinx.serialization.json.JsonArray(labels.map { JsonPrimitive(it) }))
            }
        }
        val request = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/$repo/issues"))
            .timeout(Duration.ofSeconds(20))
            .header("authorization", "Bearer $key")
            .header("accept", "application/vnd.github+json")
            .header("content-type", "application/json")
            .header("x-github-api-version", "2022-11-28")
            .header("user-agent", "jude-feedback")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
            .build()
        return try {
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            val json = runCatching {
                if (response.body().isBlank()) null else dev.jude.contracts.JudeJson
                    .decodeFromString<JsonObject>(response.body())
            }.getOrNull()
            val message = when {
                json?.get("errors") != null ->
                    "${json["message"]?.jsonPrimitive?.content ?: "Validation Failed"} ${json["errors"]}"
                else -> json?.get("message")?.jsonPrimitive?.content ?: response.body()
            }
            log.info("github issue post status={} repo={}", response.statusCode(), repo)
            Posted(response.statusCode() in 200..299, response.statusCode(), json, message.take(300))
        } catch (
            // The GitHub call spans DNS, TLS, HTTP, and JSON; any failure means "not posted".
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            Posted(false, 0, null, "Could not reach GitHub: ${err.message ?: "network error"}")
        }
    }
}

// ---------------------------------------------------------------------- validation

private const val MAX_TITLE = 120
private const val MAX_ISSUE_BODY = 20_000
private val REPO_PATTERN = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
private val FREQUENCIES = listOf("always", "often", "sometimes", "once")
private val SEVERITIES = listOf("low", "medium", "high", "blocker")
private val IMPORTANCES = listOf("nice-to-have", "important", "critical")

internal class Invalid(message: String) : Exception(message)

enum class Kind(val wire: String, val label: String) {
    Bug("bug", "bug report"),
    Feature("feature", "feature request"),
    Feedback("feedback", "feedback");

    val labels: List<String>
        get() = when (this) {
            Bug -> listOf("bug")
            Feature -> listOf("enhancement")
            Feedback -> listOf("feedback")
        }

    companion object {
        fun of(value: String): Kind =
            entries.firstOrNull { it.wire == value } ?: throw Invalid("kind must be \"bug\", \"feature\", or \"feedback\".")
    }
}

data class Issue(
    val kind: Kind,
    val title: String,
    val summary: String,
    val area: String,
    val context: String?,
    val steps: String? = null,
    val expected: String? = null,
    val actual: String? = null,
    val frequency: String? = null,
    val severity: String? = null,
    val proposal: String? = null,
    val useCase: String? = null,
    val alternatives: String? = null,
    val importance: String? = null,
)

private fun requiredText(args: JsonObject, name: String, min: Int, max: Int): String {
    val raw = (args[name] as? JsonPrimitive)?.content?.trim().orEmpty()
    val problem = when {
        raw.isEmpty() -> "$name is required."
        raw.length < min -> "$name must be at least $min characters; add specific detail."
        raw.length > max -> "$name must be at most $max characters."
        else -> null
    }
    if (problem != null) throw Invalid(problem)
    return raw
}

private fun optionalText(args: JsonObject, name: String, max: Int): String? {
    val raw = (args[name] as? JsonPrimitive)?.content?.trim().orEmpty()
    if (raw.isEmpty()) return null
    if (raw.length > max) throw Invalid("$name must be at most $max characters.")
    return raw
}

private fun enumerated(args: JsonObject, name: String, allowed: List<String>): String {
    val raw = (args[name] as? JsonPrimitive)?.content
    if (raw !in allowed) throw Invalid("$name must be one of: ${allowed.joinToString(", ")}.")
    return raw!!
}

fun parseIssue(args: JsonObject): Issue {
    val kind = Kind.of((args["kind"] as? JsonPrimitive)?.content ?: "")
    val title = requiredText(args, "title", 5, MAX_TITLE)
    val summary = requiredText(args, "summary", 10, 2000)
    val area = requiredText(args, "area", 2, 60)
    val context = optionalText(args, "context", 2000)

    return when (kind) {
        Kind.Bug -> Issue(
            kind = kind,
            title = title,
            summary = summary,
            area = area,
            context = context,
            steps = requiredText(args, "steps", 10, 3000),
            expected = requiredText(args, "expected", 5, 1000),
            actual = requiredText(args, "actual", 5, 1000),
            frequency = enumerated(args, "frequency", FREQUENCIES),
            severity = enumerated(args, "severity", SEVERITIES),
        )

        Kind.Feature -> Issue(
            kind = kind,
            title = title,
            summary = summary,
            area = area,
            context = context,
            proposal = requiredText(args, "proposal", 10, 3000),
            useCase = requiredText(args, "useCase", 10, 2000),
            alternatives = optionalText(args, "alternatives", 2000),
            importance = enumerated(args, "importance", IMPORTANCES),
        )

        Kind.Feedback -> Issue(kind = kind, title = title, summary = summary, area = area, context = context)
    }
}

// ---------------------------------------------------------------------- rendering

private fun singleLine(value: String?, max: Int = 120): String =
    (value ?: "").replace(Regex("\\s+"), " ").trim().take(max)

private fun section(title: String, value: String): String = "## $title\n\n$value\n"

fun renderIssueBody(
    issue: Issue,
    deviceContext: JsonObject,
    now: Instant,
    conversationId: String? = null,
): String {
    val parts = mutableListOf(section("Area", issue.area))
    val device = deviceContext.string("device")?.let { singleLine(it, 80) } ?: "unknown"
    val androidVersion = deviceContext.string("androidVersion")
    val sdk = deviceContext.string("sdkInt")
    val android = if (androidVersion != null) {
        "${singleLine(androidVersion, 40)} (API ${singleLine(sdk, 10)})"
    } else {
        "unknown"
    }
    val appVersion = deviceContext.string("appVersion")
    val appCode = deviceContext.string("appVersionCode")
    val app = if (appVersion != null) {
        "${singleLine(appVersion, 40)}${appCode?.let { " (${singleLine(it, 10)})" } ?: ""}"
    } else {
        "unknown"
    }

    when (issue.kind) {
        Kind.Bug -> parts += listOf(
            section("Summary", issue.summary),
            section("Steps to reproduce", issue.steps.orEmpty()),
            section("Expected behavior", issue.expected.orEmpty()),
            section("Actual behavior", issue.actual.orEmpty()),
            section("Frequency", issue.frequency.orEmpty()),
            section("Severity", issue.severity.orEmpty()),
        )

        Kind.Feature -> {
            parts += listOf(
                section("Problem or need", issue.summary),
                section("Proposed behavior", issue.proposal.orEmpty()),
                section("Use case", issue.useCase.orEmpty()),
            )
            issue.alternatives?.let { parts += section("Alternatives considered", it) }
            parts += section("Importance", issue.importance.orEmpty())
        }

        Kind.Feedback -> parts += section("Feedback", issue.summary)
    }

    parts += section(
        "Environment",
        listOfNotNull(
            "- Device: $device",
            "- Android: $android",
            "- Jude: $app",
            "- Locale: ${deviceContext.string("locale")?.let { singleLine(it, 40) } ?: "unknown"}",
            conversationId?.takeIf { it.isNotBlank() }
                ?.let { "- Conversation: ${singleLine(it, 80)}" },
            "- Reported: ${now}",
        ).joinToString("\n"),
    )
    issue.context?.let { parts += section("Additional context", it) }
    return parts.joinToString("\n").trim() + "\n"
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

/**
 * Builds the phone's Allow / Cancel sheet as a structured form: the issue title is the sheet title,
 * the kind names the action, and each report section becomes its own label/value row. Keeping the
 * facts in fields (instead of a prose message) is what selects the form layout on the phone.
 */
internal fun confirmationPrompt(issue: Issue): JsonObject = buildJsonObject {
    put("title", singleLine(issue.title, 80))
    put("kind", issue.kind.label.replaceFirstChar { it.uppercase() }.take(24))
    put("message", "Files this ${issue.kind.label} on GitHub after you allow it.")
    put(
        "fields",
        JsonArray(
            confirmationFields(issue).map { (label, value) ->
                buildJsonObject {
                    put("label", label)
                    put("value", value)
                }
            },
        ),
    )
    put("allowLabel", "File issue")
}

private fun confirmationFields(issue: Issue): List<Pair<String, String>> {
    val fields = mutableListOf<Pair<String, String>>()
    fun add(label: String, value: String?) {
        val text = value?.trim().orEmpty()
        if (text.isNotEmpty()) fields += label to text.take(160)
    }
    add("Area", issue.area)
    when (issue.kind) {
        Kind.Bug -> {
            add("Summary", issue.summary)
            add("Steps", issue.steps)
            add("Expected", issue.expected)
            add("Actual", issue.actual)
            add("Frequency", issue.frequency)
            add("Severity", issue.severity)
        }

        Kind.Feature -> {
            add("Problem", issue.summary)
            add("Proposal", issue.proposal)
            add("Use case", issue.useCase)
            add("Alternatives", issue.alternatives)
            add("Importance", issue.importance)
        }

        Kind.Feedback -> add("Feedback", issue.summary)
    }
    add("Context", issue.context)
    return fields.take(8)
}
