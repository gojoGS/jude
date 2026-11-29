package dev.jude.server

import dev.jude.contracts.ConversationTools
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Executes the conversation catalog. The store owns ranking and limits; this layer validates the
 * arguments and shapes a short, model-readable result. Whole transcripts never leave the database.
 *
 * Tool calls arrive over the loopback MCP port without a conversation id, so [currentConversation]
 * names the thread doing the asking when exactly one turn is in flight; that thread is left out of
 * its own results. [onHits] lets the turn stream one chip per hit; a hit list that cannot be
 * attributed to a turn is still returned to the model.
 */
class ConversationService(
    private val database: Database,
    private val currentConversation: () -> String? = { null },
    private val onHits: suspend (List<Database.ConversationHit>) -> Unit = {},
) {
    suspend fun call(name: String, args: JsonObject): ToolOutcome = when (name) {
        "conversation_search" -> search(args)
        else -> ToolOutcome(false, "unknown conversation tool: $name")
    }

    private suspend fun search(args: JsonObject): ToolOutcome {
        val query = text(args, "query").trim()
        if (query.isEmpty()) return ToolOutcome(false, "query must not be blank")
        if (query.length > ConversationTools.MAX_QUERY_LENGTH) {
            return ToolOutcome(
                false,
                "query must be at most ${ConversationTools.MAX_QUERY_LENGTH} characters",
            )
        }

        val limit = (args["limit"] as? JsonPrimitive)?.intOrNull ?: ConversationTools.DEFAULT_LIMIT
        if (limit !in 1..ConversationTools.MAX_LIMIT) {
            return ToolOutcome(false, "limit must be between 1 and ${ConversationTools.MAX_LIMIT}")
        }

        val sinceText = text(args, "sinceIso").trim()
        val sinceMillis = if (sinceText.isEmpty()) {
            null
        } else {
            parseSince(sinceText) ?: return ToolOutcome(
                false,
                "sinceIso must be an ISO date or timestamp, for example 2026-11-12 or " +
                    "2026-11-12T09:00:00Z",
            )
        }

        val hits = try {
            database.searchConversations(query, limit, sinceMillis, currentConversation())
        } catch (invalid: IllegalArgumentException) {
            return ToolOutcome(false, invalid.message ?: "invalid conversation search")
        }

        if (hits.isNotEmpty()) {
            // A chip is a convenience; never turn a stream failure into a failed search.
            runCatching { onHits(hits) }
        }

        return ToolOutcome(
            ok = true,
            message = when (hits.size) {
                0 -> "No earlier conversation matches \"$query\"."
                1 -> "Found 1 earlier conversation."
                else -> "Found ${hits.size} earlier conversations."
            },
            data = buildJsonArray {
                for (hit in hits) {
                    add(
                        buildJsonObject {
                            put("conversationId", hit.conversationId)
                            put("title", hit.title)
                            put("updatedAt", Instant.ofEpochMilli(hit.updatedAt).toString())
                            put("snippet", hit.snippet)
                        },
                    )
                }
            },
        )
    }

    /** Accepts a full instant, an offset timestamp, or a bare date interpreted as UTC midnight. */
    private fun parseSince(raw: String): Long? =
        runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDate.parse(raw).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
                .getOrNull()

    private fun text(args: JsonObject, name: String): String =
        (args[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
