package dev.jude.server

import org.slf4j.Logger
import java.nio.file.Files
import java.nio.file.Path

/**
 * One-time, idempotent adoption of the runtime files older builds wrote beside `config.json`.
 *
 * The workspace and the agent config are deliberately left behind: both are regenerated under the
 * new home, so moving them would only carry stale state forward. A missing or unreadable file is
 * logged and skipped; startup must never fail because adoption could not complete.
 */
object RuntimeHome {
    private val files = listOf("state.db", "state.db-wal", "state.db-shm", "settings.json", "pairing.txt")

    fun adopt(config: ServerConfig, log: Logger) {
        runCatching { adopt(config.home, config.configFile.parent, log) }
            .onFailure { log.warn("legacy runtime adoption failed: {}", it.message) }
    }

    private fun adopt(home: Path, configParent: Path?, log: Logger) {
        if (configParent == null) return
        val legacy = configParent.toAbsolutePath().normalize()
        val target = home.toAbsolutePath().normalize()
        if (legacy == target) return
        // A database already in the new home means adoption happened (or the user migrated).
        if (Files.exists(target.resolve("state.db"))) return
        if (!Files.exists(legacy.resolve("state.db"))) return

        var moved = 0
        for (name in files) {
            val source = legacy.resolve(name)
            if (!Files.exists(source)) continue
            if (moveFile(source, target.resolve(name), log)) moved++
        }
        val attachments = legacy.resolve("attachments")
        if (Files.isDirectory(attachments)) {
            moved += moveTree(attachments, target.resolve("attachments"), log)
        }
        val tls = legacy.resolve("tls")
        if (Files.isDirectory(tls)) {
            moved += moveTree(tls, target.resolve("tls"), log)
        }
        log.warn("adopted {} legacy runtime path(s) from {} into {}", moved, legacy, target)
    }

    /** Moves one file, or an entire directory tree when the target does not replace it. */
    private fun moveTree(source: Path, target: Path, log: Logger): Int {
        if (Files.isDirectory(source)) {
            runCatching { Files.createDirectories(target) }
                .onFailure { log.warn("could not create {}: {}", target, it.message) }
            val children = runCatching { Files.list(source).use { it.toList() } }
                .getOrElse {
                    log.warn("could not list {}: {}", source, it.message)
                    return 0
                }
            var moved = 0
            for (child in children) {
                moved += moveTree(child, target.resolve(child.fileName.toString()), log)
            }
            runCatching { Files.deleteIfExists(source) }
                .onFailure { log.warn("could not remove {}: {}", source, it.message) }
            return moved
        }
        return if (moveFile(source, target, log)) 1 else 0
    }

    private fun moveFile(source: Path, target: Path, log: Logger): Boolean = runCatching {
        target.parent?.let { Files.createDirectories(it) }
        Files.move(source, target)
        log.info("adopted {}", source)
        true
    }.getOrElse { err ->
        log.warn("could not adopt {}: {}", source, err.message)
        false
    }
}
