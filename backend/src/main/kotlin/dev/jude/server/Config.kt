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
    /** Whether the local `browse` MCP server is available; off where no browser runs. */
    val browse: Boolean? = null,
)

/** Validated, path-resolved configuration. Nothing downstream re-reads or re-checks these values. */
data class ServerConfig(
    val bind: String,
    val port: Int,
    val token: String,
    val configFile: Path,
    /** Runtime root; every relative runtime path resolves against it, never the config file. */
    val home: Path,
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
    val pairingFile: Path = home.resolve("pairing.txt"),
    val settingsFile: Path = home.resolve("settings.json"),
    /** User-configured remote MCP servers; may carry bearer tokens, so it stays owner-only. */
    val mcpFile: Path = home.resolve("mcp.json"),
    /** The phone's task list, mirrored here so a reinstall can restore it. */
    val remindersFile: Path = home.resolve("reminders.json"),
    /** The local `browse` MCP server needs a browser on the backend host. */
    val browse: Boolean = true,
) {
    companion object {
        private val repoCandidates = listOf(
            "config/config.json",
            "../config/config.json",
            "config.json",
        )

        /** Absolute runtime root: `JUDE_HOME`, then the platform state directory. */
        private fun defaultHome(): Path {
            System.getenv("JUDE_HOME")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                return Paths.get(it).toAbsolutePath().normalize()
            }
            if (System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
                System.getenv("LOCALAPPDATA")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    return Paths.get(it).resolve("Jude").toAbsolutePath().normalize()
                }
            }
            System.getenv("XDG_STATE_HOME")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                return Paths.get(it).resolve("jude").toAbsolutePath().normalize()
            }
            return Paths.get(System.getProperty("user.home"))
                .resolve(".local/state/jude")
                .toAbsolutePath()
                .normalize()
        }

        /** A deployment flag such as `JUDE_BROWSE=0`; anything unrecognised keeps the default. */
        private fun envFlag(name: String, fallback: Boolean): Boolean =
            when (System.getenv(name)?.trim()?.lowercase(java.util.Locale.ROOT)) {
                "0", "false", "no", "off" -> false
                "1", "true", "yes", "on" -> true
                else -> fallback
            }

        /**
         * Explicit path wins, then `JUDE_CONFIG`, then `home/config.json`, then the known repo
         * layouts. [homeOverride] exists only for deterministic tests; production resolves the home
         * from the environment.
         */
        // The complexity is the precedence chain: every `?:` is one documented fallback.
        @Suppress("CyclomaticComplexMethod")
        fun load(explicit: String? = null, homeOverride: Path? = null): ServerConfig {
            val home = (homeOverride ?: defaultHome()).toAbsolutePath().normalize()
            val requested = explicit
                ?: System.getenv("JUDE_CONFIG")
                ?: home.resolve("config.json").takeIf { Files.isRegularFile(it) }?.toString()
                ?: repoCandidates.firstOrNull { Files.isRegularFile(Paths.get(it)) }
                ?: repoCandidates.first()

            val file = Paths.get(requested).toAbsolutePath().normalize()
            require(Files.isRegularFile(file)) {
                "missing config file: $file (copy config/config.example.json and fill it in)"
            }
            val raw = JudeJson.decodeFromString<ConfigFile>(Files.readString(file))
            val base = file.parent ?: Paths.get(".").toAbsolutePath()

            // Runtime state always lives under home; only source credentials stay config-relative.
            fun resolve(value: String?, fallback: String): Path {
                val relative = if (value.isNullOrBlank()) Paths.get(fallback) else Paths.get(value)
                return if (relative.isAbsolute) relative.normalize()
                else home.resolve(relative).normalize()
            }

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
                home = home,
                workspace = resolve(raw.workspace, "workspace"),
                opencodePort = raw.opencodePort ?: 4097,
                opencodeCommand = raw.opencodeCommand?.trim()?.takeIf { it.isNotEmpty() } ?: "opencode",
                agent = raw.agent?.trim()?.takeIf { it.isNotEmpty() } ?: "jude",
                mcpPort = raw.mcpPort ?: 8788,
                feedbackMcpPort = raw.feedbackMcpPort ?: 8789,
                feedbackRepo = raw.feedbackRepo?.trim()?.takeIf { it.isNotEmpty() } ?: "gojoGS/jude",
                githubToken = githubToken,
                attachmentsDir = resolve(raw.attachmentsDir, "attachments"),
                databaseFile = resolve(raw.databaseFile, "state.db"),
                localProperties = raw.localProperties
                    ?.let { base.resolve(it).normalize() }
                    ?: base.resolve("../local.properties").normalize()
                        .takeIf { Files.isRegularFile(it) },
                requestTimeoutMs = raw.requestTimeoutMs ?: 45_000,
                // A turn that may use 60 model steps needs more than the old three-minute cap.
                turnIdleTimeoutMs = raw.turnIdleTimeoutMs ?: 600_000,
                serverName = raw.serverName?.trim()?.takeIf { it.isNotEmpty() } ?: "Jude",
                tls = raw.tls == true,
                pairingFile = resolve(raw.pairingFile, "pairing.txt"),
                settingsFile = home.resolve("settings.json"),
                browse = raw.browse ?: envFlag("JUDE_BROWSE", true),
            )
        }
    }
}
