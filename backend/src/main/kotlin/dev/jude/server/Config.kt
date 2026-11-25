package dev.jude.server

import dev.jude.contracts.JudeJson
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Raw shape of `config/config.json`. Every field is optional so an older config written for the
 * retired Node backend still loads here; the defaults below fill the gaps.
 */
@Serializable
private data class ConfigFile(
    val bind: String? = null,
    val port: Int? = null,
    val token: String? = null,
    val workspace: String? = null,
    val opencodePort: Int? = null,
    val opencodeCommand: String? = null,
    val agent: String? = null,
    val mcpPort: Int? = null,
    val feedbackMcpPort: Int? = null,
    val feedbackRepo: String? = null,
    val githubToken: String? = null,
    val attachmentsDir: String? = null,
    val databaseFile: String? = null,
    val localProperties: String? = null,
    val requestTimeoutMs: Long? = null,
    val turnIdleTimeoutMs: Long? = null,
    val serverName: String? = null,
    val tls: Boolean? = null,
    val pairingFile: String? = null,
)

/** Validated, path-resolved configuration. Nothing downstream re-reads or re-checks these values. */
data class ServerConfig(
    val bind: String,
    val port: Int,
    val token: String,
    val configFile: Path,
    val workspace: Path,
    val opencodePort: Int,
    val opencodeCommand: String,
    val agent: String,
    val mcpPort: Int,
    val feedbackMcpPort: Int,
    val feedbackRepo: String,
    val githubToken: String?,
    val attachmentsDir: Path,
    val databaseFile: Path,
    val localProperties: Path?,
    val requestTimeoutMs: Long,
    val turnIdleTimeoutMs: Long,
    val serverName: String = "Jude",
    val tls: Boolean = false,
    val pairingFile: Path = Paths.get("config/pairing.txt"),
) {
    companion object {
        private val defaultCandidates = listOf(
            "config/config.json",
            "../config/config.json",
            "config.json",
        )

        /** Explicit path wins, then `JUDE_CONFIG`, then the known repo layouts. */
        fun load(explicit: String? = null): ServerConfig {
            val requested = explicit
                ?: System.getenv("JUDE_CONFIG")
                ?: defaultCandidates.firstOrNull { Files.isRegularFile(Paths.get(it)) }
                ?: defaultCandidates.first()

            val file = Paths.get(requested).toAbsolutePath().normalize()
            require(Files.isRegularFile(file)) {
                "missing config file: $file (copy config/config.example.json and fill it in)"
            }
            val raw = JudeJson.decodeFromString<ConfigFile>(Files.readString(file))
            val base = file.parent ?: Paths.get(".").toAbsolutePath()

            fun resolve(value: String?, fallback: Path): Path =
                if (value.isNullOrBlank()) fallback.normalize()
                else base.resolve(value).normalize()

            val token = raw.token?.trim().orEmpty()
            require(token.isNotEmpty()) { "config.token is required (the phone's shared secret)" }

            val port = raw.port ?: 8787
            require(port in 1..65535) { "config.port out of range: $port" }

            val githubToken = (System.getenv("GITHUB_TOKEN") ?: raw.githubToken)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            return ServerConfig(
                bind = raw.bind?.trim()?.takeIf { it.isNotEmpty() } ?: "127.0.0.1",
                port = port,
                token = token,
                configFile = file,
                workspace = resolve(raw.workspace, base.resolve("workspace")),
                opencodePort = raw.opencodePort ?: 4097,
                opencodeCommand = raw.opencodeCommand?.trim()?.takeIf { it.isNotEmpty() } ?: "opencode",
                agent = raw.agent?.trim()?.takeIf { it.isNotEmpty() } ?: "jude",
                mcpPort = raw.mcpPort ?: 8788,
                feedbackMcpPort = raw.feedbackMcpPort ?: 8789,
                feedbackRepo = raw.feedbackRepo?.trim()?.takeIf { it.isNotEmpty() } ?: "gojoGS/jude",
                githubToken = githubToken,
                attachmentsDir = resolve(raw.attachmentsDir, base.resolve("attachments")),
                databaseFile = resolve(raw.databaseFile, base.resolve("state.db")),
                localProperties = raw.localProperties
                    ?.let { base.resolve(it).normalize() }
                    ?: base.resolve("../local.properties").normalize()
                        .takeIf { Files.isRegularFile(it) },
                requestTimeoutMs = raw.requestTimeoutMs ?: 45_000,
                turnIdleTimeoutMs = raw.turnIdleTimeoutMs ?: 180_000,
                serverName = raw.serverName?.trim()?.takeIf { it.isNotEmpty() } ?: "Jude",
                tls = raw.tls == true,
                pairingFile = resolve(raw.pairingFile, base.resolve("pairing.txt")),
            )
        }
    }
}
