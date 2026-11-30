package dev.jude.assistant.backend

/**
 * The persisted pairing, including the display fields.
 *
 * Storage lives in [BackendConfig], which encrypts [token] with an Android Keystore AES-GCM key.
 * This class is only the value handed between the pairing API and that store.
 */
class BackendPairingState(
    val baseUrl: String,
    val deviceId: String,
    val token: String,
    val tlsFingerprint: String?,
    val serverName: String,
    val deviceName: String,
) {
    fun connection(): BackendConnection =
        BackendConnection(baseUrl, token, BackendSource.SAVED, tlsFingerprint)

    override fun toString(): String =
        "BackendPairingState(baseUrl=$baseUrl, deviceId=$deviceId, server=$serverName)"
}
