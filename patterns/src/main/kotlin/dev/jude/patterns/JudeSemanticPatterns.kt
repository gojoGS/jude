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
         * Tool argument JSON is meant to be read in `ToolPayloads`, which is the only excluded
         * file. The other `org.json.JSONObject` reads in the app stay in scope on purpose: the text
         * gate only looked at the three device-action files, while the intent is not file-bound.
         */
        val toolJsonReads = semanticPattern("tool_json_reads") {
            call {
                callee.ownerType("org.json.JSONObject")
                callee.nameIn("optString", "optInt", "optLong", "optBoolean", "has", "optJSONObject")
            }
            exclude { fileNamed("ToolPayloads.kt") }
            report("Tool JSON belongs in ToolPayloads.")
        }

        /**
         * The device-action listener may not block. Reachability starts at the handler the stream
         * calls, so waits on other threads stay out of the report.
         */
        val listenerBlockingWaits = semanticPattern("listener_blocking_waits") {
            call { callee.symbol("java.lang.Thread.sleep") }
            call { callee.symbol("java.util.concurrent.locks.Condition.await") }
            call { callee.symbol("java.util.concurrent.CountDownLatch.await") }
            call { callee.symbol("java.util.concurrent.TimeUnit.sleep") }
            reachableFrom("dev.jude.assistant.devices.DeviceActionClient.handleCall")
            report("Do not block the device-action listener thread.")
        }
    }
}
