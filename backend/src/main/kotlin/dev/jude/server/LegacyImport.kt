package dev.jude.server

import dev.jude.contracts.AttachmentInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * One-time import of the retired Node backend's `config/state.json`. Runs only on an empty conversation table,
 * never deletes the source, and copies attachment bytes into the new store instead of moving them, so
 * both backends can run side by side afterwards.
 */
class LegacyStateImport(
    private val config: ServerConfig,
    private val database: Database,
    private val attachments: Attachments,
) {
    private val log = LoggerFactory.getLogger(LegacyStateImport::class.java)

    suspend fun run() {
        if (database.conversationCount() > 0) return
        val base = config.configFile.parent ?: return
        val file = base.resolve("state.json")
        if (!Files.isRegularFile(file)) return

        val root = runCatching {
            dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(Files.readString(file))
        }.getOrElse {
            log.warn("legacy state.json unreadable: {}", it.message)
            return
        }

        var conversations = 0
        (root["conversations"] as? JsonObject)?.forEach { (id, value) ->
            val entry = value as? JsonObject ?: return@forEach
            database.importConversation(
                id = id,
                sessionId = (entry["sessionID"] as? JsonPrimitive)?.content,
                title = (entry["title"] as? JsonPrimitive)?.content.orEmpty(),
                updatedAt = (entry["updatedAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0,
                messagesJson = entry["messages"]?.toString() ?: "[]",
                createdAt = (entry["created"] as? JsonPrimitive)?.content
                    ?: java.time.Instant.now().toString(),
            )
            conversations++
        }

        var copied = 0
        (root["attachments"] as? JsonObject)?.forEach { (id, value) ->
            val entry = value as? JsonObject ?: return@forEach
            if (!Attachments.ID.matches(id)) return@forEach
            val source = base.resolve("attachments").resolve(id)
            if (!Files.isRegularFile(source)) return@forEach
            val target: Path = attachments.pathFor(id)
            if (!Files.isRegularFile(target)) {
                Files.createDirectories(target.parent)
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
                copied++
            }
            database.insertAttachment(
                AttachmentInfo(
                    id = id,
                    name = (entry["name"] as? JsonPrimitive)?.content ?: "attachment",
                    mime = (entry["mime"] as? JsonPrimitive)?.content ?: "application/octet-stream",
                    size = (entry["size"] as? JsonPrimitive)?.content?.toLongOrNull()
                        ?: Files.size(target),
                ),
            )
        }

        if (conversations > 0 || copied > 0) {
            log.info("imported legacy state: {} conversations, {} attachments", conversations, copied)
        }
    }
}
