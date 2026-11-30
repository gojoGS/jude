package dev.jude.patterns

import io.github.gojogs.patterns.semantic.SemanticPattern
import io.github.gojogs.patterns.semantic.SemanticPatternProvider
import io.github.gojogs.patterns.semantic.semanticPattern

/** Resolution-dependent gates. Their findings are decidable only against the app's classpath. */
class JudeSemanticPatterns : SemanticPatternProvider {

    override fun semanticPatterns(): List<SemanticPattern> = listOf(
        buildConfigBackendReads,
        toolJsonReads,
        listenerBlockingWaits,
    )

    companion object {
        /**
         * The only `BuildConfig.BACKEND_*` reads allowed are the defaults `BackendConfig` itself
         * installs; a read from anywhere else bypasses the saved settings.
         */
        val buildConfigBackendReads = semanticPattern("buildconfig_backend_reads") {
            read {
                ownerType("dev.jude.assistant.BuildConfig")
                nameStartsWith("BACKEND_")
            }
            exclude { enclosingClass("dev.jude.assistant.backend.BackendConfig") }
            report("Backend configuration belongs in BackendConfig.")
        }

        /**
         * Tool argument JSON is meant to be read in `ToolPayloads`. The files below are JSON
         * boundaries of their own (HTTP clients, backups, the voice sockets); a new file that
         * reads `org.json` must be added here on purpose, and tool arguments still belong in
         * `ToolPayloads`.
         */
        val toolJsonReads = semanticPattern("tool_json_reads") {
            call {
                callee.ownerType("org.json.JSONObject")
                callee.nameIn("optString", "optInt", "optLong", "optBoolean", "has", "optJSONObject")
            }
            exclude {
                fileNamed(
                    "ToolPayloads.kt",
                    "AssistantSettings.kt",
                    "BackendHttp.kt",
                    "BackupApi.kt",
                    "BackupArchive.kt",
                    "BackupGateway.kt",
                    "BackupSchedule.kt",
                    "BackupViewModel.kt",
                    "DevicesApi.kt",
                    "DiagnosticsReport.kt",
                    "JudeBackend.kt",
                    "KnowledgeApi.kt",
                    "McpServersApi.kt",
                    "PhoneBackup.kt",
                    "SonioxSttEngine.kt",
                    "SonioxTtsEngine.kt",
                    "SpotifyApi.kt",
                    "SpotifyAuth.kt",
                    "TokenProvider.kt",
                )
            }
            report("Tool JSON belongs in ToolPayloads; a new JSON boundary needs an entry here.")
        }

        /**
         * The device-action listener may not block. Location, Spotify startup, and the listener
         * connection wait behind a deadline; the rule targets unbounded waits on that thread.
         */
        val listenerBlockingWaits = semanticPattern("listener_blocking_waits") {
            call { callee.symbol("java.lang.Thread.sleep") }
            call { callee.symbol("java.util.concurrent.locks.Condition.await") }
            call { callee.symbol("java.util.concurrent.CountDownLatch.await") }
            call { callee.symbol("java.util.concurrent.TimeUnit.sleep") }
            reachableFrom("dev.jude.assistant.devices.DeviceActionClient.handleCall")
            exclude {
                enclosingClass(
                    "dev.jude.assistant.actions.LocationActions",
                    "dev.jude.assistant.backend.SpotifyApi",
                    "dev.jude.assistant.voice.ListenerConnection",
                )
            }
            report("Do not block the device-action listener thread.")
        }
    }
}
