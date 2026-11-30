package dev.jude.assistant.devices

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One row of `GET /devices`. There is deliberately no token or hash field: the listing route does
 * not send one, and nothing here can accidentally render one.
 */
data class PairedDevice(
    val id: String,
    val name: String,
    val createdAt: String,
    val lastSeenAt: String? = null,
    val revokedAt: String? = null,
)

/** A device row ready to draw: dates already worded, and the current-phone marker decided. */
data class DeviceRowView(
    val id: String,
    val name: String,
    val created: String,
    val lastSeen: String?,
    val current: Boolean,
    val revoked: Boolean,
)

/**
 * Formatting for the devices screen and its Settings summary. Kept free of Android so relative
 * times, the current-phone marker, and the "latest seen" choice stay unit-tested.
 */
object DevicesView {

    /** A pairing migrated from the build config has no real device id to match. */
    const val LEGACY_ID = "legacy"

    private val CREATED = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
    private val SHORT_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    fun rows(
        devices: List<PairedDevice>,
        currentDeviceId: String?,
        now: Long,
        zone: ZoneId,
        locale: Locale = Locale.US,
    ): List<DeviceRowView> = devices.map { device ->
        DeviceRowView(
            id = device.id,
            name = device.name,
            created = createdLabel(device.createdAt, zone, locale).orEmpty(),
            lastSeen = lastSeenLabel(device.lastSeenAt, now, zone, locale),
            current = isCurrent(device.id, currentDeviceId),
            revoked = device.revokedAt != null,
        )
    }

    /**
     * Only a stored, real device id can mark a row. A blank id or the `legacy` placeholder means
     * the phone cannot know which row is its own, so no marker is drawn rather than guessing by
     * name.
     */
    fun isCurrent(deviceId: String, currentDeviceId: String?): Boolean {
        val current = currentDeviceId?.trim().orEmpty()
        return current.isNotEmpty() && current != LEGACY_ID && deviceId == current
    }

    /** `null` when the timestamp is absent or unreadable; the screen then says "Never seen". */
    fun lastSeenLabel(
        raw: String?,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.US,
    ): String? = lastSeenLabel(parseInstant(raw), now, zone, locale)

    fun lastSeenLabel(
        at: Long?,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.US,
    ): String? {
        if (at == null) return null
        val elapsed = (now - at).coerceAtLeast(0L)
        return when {
            elapsed < 60_000L -> "just now"
            elapsed < 3_600_000L -> "${elapsed / 60_000L} min ago"
            elapsed < 86_400_000L -> "${elapsed / 3_600_000L} h ago"
            elapsed < 7 * 86_400_000L -> {
                val days = elapsed / 86_400_000L
                if (days == 1L) "1 day ago" else "$days days ago"
            }
            else -> Instant.ofEpochMilli(at).atZone(zone).format(
                SHORT_DATE.withLocale(locale),
            )
        }
    }

    /** `null` when the backend's ISO-8601 value cannot be read. */
    fun createdLabel(raw: String?, zone: ZoneId, locale: Locale = Locale.US): String? {
        val at = parseInstant(raw) ?: return null
        return Instant.ofEpochMilli(at).atZone(zone).format(CREATED.withLocale(locale))
    }

    /** The newest last-seen among devices that are still paired, for the Settings summary. */
    fun latestSeen(devices: List<PairedDevice>): Long? = devices
        .asSequence()
        .filter { it.revokedAt == null }
        .mapNotNull { parseInstant(it.lastSeenAt) }
        .maxOrNull()

    fun parseInstant(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
    }
}
