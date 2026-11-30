package dev.jude.server

import org.slf4j.Logger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit

/** A usable self-signed keystore. [password] never leaves this object except into Netty. */
data class TlsMaterial(
    val keyStore: KeyStore,
    val keyStorePath: Path,
    val password: String,
    val fingerprint: String,
)

/**
 * Opt-in TLS material. A PKCS12 self-signed certificate is generated with the `keytool` shipped in
 * the running JDK on first use. Every failure degrades to plain HTTP: TLS must never be the reason
 * the backend does not start.
 */
object Tls {
    private const val ALIAS = "jude"
    private const val PASSWORD_FILE = "password"
    private const val STORE_FILE = "jude.p12"

    fun prepare(config: ServerConfig, log: Logger): TlsMaterial? {
        val dir = config.home.resolve("tls")
        val store = dir.resolve(STORE_FILE)
        val passwordFile = dir.resolve(PASSWORD_FILE)
        return try {
            Files.createDirectories(dir)
            if (!Files.isRegularFile(store) || !Files.isRegularFile(passwordFile)) {
                generate(config, store, passwordFile, log)
            }
            try {
                load(store, passwordFile)
            } catch (
                // A stale keystore can fail through IO, the key store, or the password file.
                @Suppress("TooGenericExceptionCaught") existing: Exception,
            ) {
                log.warn("existing TLS material is unusable, regenerating: {}", existing.message)
                Files.deleteIfExists(store)
                Files.deleteIfExists(passwordFile)
                generate(config, store, passwordFile, log)
                load(store, passwordFile)
            }
        } catch (
            // TLS setup fails through the keystore, filesystem, and certificate generation.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            log.warn("TLS unavailable, falling back to plain HTTP: {}", err.message)
            null
        }
    }

    private fun generate(config: ServerConfig, store: Path, passwordFile: Path, log: Logger) {
        Files.deleteIfExists(store)
        val password = ByteArray(24)
            .also { SecureRandom().nextBytes(it) }
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        val keytool = keytoolPath()
        val san = sanList(config.bind)
        val command = listOf(
            keytool,
            "-genkeypair",
            "-alias", ALIAS,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "3650",
            "-dname", "CN=Jude",
            "-ext", "SAN=$san",
            "-storetype", "PKCS12",
            "-keystore", store.toString(),
            "-storepass", password,
            "-keypass", password,
        )
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(30, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        val output = runCatching { process.inputStream.bufferedReader().readText() }.getOrDefault("")
        check(finished && process.exitValue() == 0) {
            "keytool failed (exit=${if (finished) process.exitValue() else "timeout"}): ${output.take(300)}"
        }
        check(Files.isRegularFile(store)) { "keytool did not create $store" }
        Files.writeString(passwordFile, password)
        restrictToOwner(passwordFile)
        restrictToOwner(store)
        log.info("generated TLS certificate at {}", store)
    }

    private fun load(store: Path, passwordFile: Path): TlsMaterial {
        val password = Files.readString(passwordFile).trim()
        check(password.isNotEmpty()) { "empty TLS password file" }
        val keyStore = KeyStore.getInstance("PKCS12")
        Files.newInputStream(store).use { keyStore.load(it, password.toCharArray()) }
        val certificate = keyStore.getCertificate(ALIAS) as? X509Certificate
            ?: error("keystore has no $ALIAS certificate")
        return TlsMaterial(keyStore, store, password, fingerprint(certificate))
    }

    fun fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString(":") { "%02X".format(it.toInt() and 0xff) }

    private fun keytoolPath(): String {
        val exe = if (System.getProperty("os.name").lowercase().contains("win")) "keytool.exe" else "keytool"
        val bundled = Paths.get(System.getProperty("java.home"), "bin", exe)
        return if (Files.isRegularFile(bundled)) bundled.toString() else "keytool"
    }

    /** SAN entries for the bind address so a DNS/IP client can at least complete the handshake. */
    private fun sanList(bind: String): String {
        val entries = mutableListOf("dns:localhost", "ip:127.0.0.1")
        val address = runCatching { java.net.InetAddress.getByName(bind) }.getOrNull()
        if (address != null && bind.matches(Regex("[0-9.]+")) ) {
            entries += "ip:$bind"
        } else if (bind.isNotBlank() && bind != "0.0.0.0" && bind != "::") {
            entries += "dns:$bind"
        }
        runCatching { java.net.InetAddress.getLocalHost().hostName }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { entries += "dns:$it" }
        return entries.distinct().joinToString(",")
    }
}
