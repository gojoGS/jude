package dev.jude.server

import dev.jude.contracts.AttachmentInfo
import dev.jude.contracts.FileSaveArgs
import dev.jude.contracts.FileSaveLimits
import dev.jude.contracts.FileTools
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Backend half of `file_save`: fetch a file the Google Workspace MCP already downloaded, copy the
 * bytes into Jude's attachment store, and return the metadata the phone's file card needs.
 */
class FileService(private val attachments: Attachments) {

    suspend fun call(name: String, args: JsonObject): ToolOutcome {
        if (name != FileTools.SAVE) return ToolOutcome(false, "Unknown file tool: $name")
        val typed = runCatching {
            JudeJson.decodeFromJsonElement(FileSaveArgs.serializer(), args)
        }.getOrNull() ?: return ToolOutcome(false, "file_save needs a download url.")
        val url = typed.url.trim()
        if (url.isEmpty()) return ToolOutcome(false, "file_save needs a download url.")
        if (url.length > FileSaveLimits.URL_MAX) {
            return ToolOutcome(false, "The download URL is longer than ${FileSaveLimits.URL_MAX} characters.")
        }
        val remote = try {
            RemoteFiles.fetch(url)
        } catch (err: RemoteFileException) {
            return ToolOutcome(false, err.message ?: "Could not fetch the file.")
        }
        val savedName = typed.name.trim().ifEmpty { remote.name }
        val savedMime = typed.mime.trim().ifEmpty { remote.mime }
        val info = try {
            attachments.putBytes(savedName, savedMime, remote.bytes)
        } catch (err: AttachmentRejected) {
            return ToolOutcome(false, err.message ?: "Could not store the file.")
        } catch (err: java.io.IOException) {
            return ToolOutcome(false, "Could not store the file: ${err.message}")
        }
        val data = JudeJson.encodeToJsonElement(AttachmentInfo.serializer(), info).jsonObject
        return ToolOutcome(true, "${info.name} is ready to download.", data)
    }
}
