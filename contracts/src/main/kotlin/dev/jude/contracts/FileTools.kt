package dev.jude.contracts

import kotlinx.serialization.Serializable

/** Caps shared by the tool schema, the backend fetch, and the attachment store. */
object FileSaveLimits {
    const val URL_MAX = 4096
    const val NAME_MAX = 120
    const val MIME_MAX = 120
}

/**
 * Server-side file tools. Unlike [PhoneTools], these run on the backend: the agent copies a file
 * the Google Workspace MCP already fetched into Jude's attachment store, and the phone downloads
 * it from there.
 */
@Serializable
data class FileSaveArgs(
    val url: String = "",
    val name: String = "",
    val mime: String = "",
)

object FileTools {
    const val SAVE = "file_save"

    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = SAVE,
            description =
                "Copy a file from an http or https download URL into Jude's own file store, so the " +
                    "user can download and open it on the phone. Use it with the Download URL that " +
                    "get_gmail_attachment_content or get_drive_file_download_url returns. The filename " +
                    "and MIME type come from the response when they are not given. The URL must be " +
                    "reachable from this server; a localhost URL from the Google MCP sidecar is normal. " +
                    "The file is capped at ${AttachmentLimits.MAX_BYTES / (1024 * 1024)} MB and expires " +
                    "from the source after about an hour. Returns the stored file's id, name, mime, and " +
                    "size. The phone draws a file card the user taps to download it.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "url" to Schemas.str(
                        description =
                            "Absolute http(s) download URL returned by the email or Drive tool, for " +
                                "example http://localhost:8000/attachments/<id>.",
                        minLength = 8,
                        maxLength = FileSaveLimits.URL_MAX,
                    ),
                    "name" to Schemas.str(
                        description =
                            "Optional filename, e.g. \"ticket.pdf\". Omit to use the name in the " +
                                "download response.",
                        maxLength = FileSaveLimits.NAME_MAX,
                    ),
                    "mime" to Schemas.str(
                        description =
                            "Optional MIME type, e.g. application/pdf. Omit to use the type in the " +
                                "download response.",
                        maxLength = FileSaveLimits.MIME_MAX,
                    ),
                ),
                required = listOf("url"),
            ),
        ),
    )

    const val instructions: String =
        "Use file_save when the user asks to save or download a Gmail attachment or a Drive file: " +
            "call the Google Workspace tool first, then pass its Download URL to file_save. Do not " +
            "paste a download URL into the reply; the phone shows a tappable file card instead."
}
