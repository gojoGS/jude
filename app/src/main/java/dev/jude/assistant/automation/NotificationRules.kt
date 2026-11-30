package dev.jude.assistant.automation

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.data.LocalJson
import java.util.Locale
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** What one rule does to a matching notification. */
@Serializable(with = NotificationRuleModeSerializer::class)
enum class NotificationRuleMode(val id: String) {
    ALLOW("allow"),
    MUTE("mute"),
    INTERRUPT("interrupt"),
    ;

    companion object {
        /** An unknown id written by a newer build loads as [ALLOW] instead of losing the rule. */
        fun fromId(raw: String): NotificationRuleMode =
            entries.firstOrNull { it.id == raw.trim().lowercase(Locale.US) } ?: ALLOW
    }
}

/** Stores the mode by its stable id; an unknown id loads as [NotificationRuleMode.ALLOW]. */
internal object NotificationRuleModeSerializer : KSerializer<NotificationRuleMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dev.jude.assistant.automation.NotificationRuleMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: NotificationRuleMode) {
        encoder.encodeString(value.id)
    }

    override fun deserialize(decoder: Decoder): NotificationRuleMode =
        NotificationRuleMode.fromId(decoder.decodeString())
}

/**
 * One per-app or per-sender rule. A blank [sender] means every notification from the package;
 * otherwise [sender] must appear in the notification title, ignoring case.
 */
@Serializable
data class NotificationRule(
    @SerialName("package") val packageName: String = "",
    val sender: String = "",
    val mode: NotificationRuleMode = NotificationRuleMode.ALLOW,
    val note: String = "",
) {
    val senderFilter: String get() = sender.trim()

    val isSenderRule: Boolean get() = senderFilter.isNotEmpty()
}

/** The JSON array stored in `jude_notification_rules`; pure so the file format is unit-tested. */
internal object NotificationRulesJson {

    const val KEY = "rules"

    /** Bump when the stored row changes shape; the store stamps it once. */
    const val SCHEMA_VERSION = 1

    fun encode(rules: List<NotificationRule>): String =
        LocalJson.encodeEach(NotificationRule.serializer(), rules.mapNotNull(NotificationRuleMatch::normalize))

    fun decode(raw: String?): List<NotificationRule> =
        LocalJson.decodeEach(raw, NotificationRule.serializer())
            .mapNotNull(NotificationRuleMatch::normalize)
}

/**
 * Rule resolution and the pure parts of their effects. No Android, so precedence, mute filtering,
 * the cap, and the quiet-hours bypass stay unit-testable.
 */
object NotificationRuleMatch {

    /** A phone holds at most this many rules; adding another is refused instead of trimming. */
    const val MAX_RULES = 50

    /**
     * The rule that wins for one notification, or null when nothing matches.
     *
     * A sender rule is more specific than a package-only rule. Among sender rules the longest
     * match wins, and an equal match keeps the rule inserted first; package-only rules also keep
     * their insertion order.
     */
    fun resolve(
        rules: List<NotificationRule>,
        packageName: String,
        sender: String? = null,
    ): NotificationRule? {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return null
        val title = sender.orEmpty()
        val matching = rules.withIndex().filter { (_, rule) ->
            rule.packageName.equals(pkg, ignoreCase = true) &&
                (!rule.isSenderRule || title.contains(rule.senderFilter, ignoreCase = true))
        }
        if (matching.isEmpty()) return null
        val senderRule = matching
            .filter { it.value.isSenderRule }
            .maxWithOrNull(compareBy({ it.value.senderFilter.length }, { -it.index }))
        return (senderRule ?: matching.minByOrNull { it.index })?.value
    }

    fun mode(rules: List<NotificationRule>, packageName: String, sender: String? = null): NotificationRuleMode =
        resolve(rules, packageName, sender)?.mode ?: NotificationRuleMode.ALLOW

    fun isMuted(rules: List<NotificationRule>, packageName: String, sender: String? = null): Boolean =
        mode(rules, packageName, sender) == NotificationRuleMode.MUTE

    fun interrupts(rules: List<NotificationRule>, packageName: String, sender: String? = null): Boolean =
        mode(rules, packageName, sender) == NotificationRuleMode.INTERRUPT

    /** True when any posting app (or sender) in [notifications] has an interrupt rule. */
    fun interruptsAny(
        rules: List<NotificationRule>,
        notifications: List<Pair<String, String>>,
    ): Boolean = notifications.any { (packageName, sender) ->
        interrupts(rules, packageName, sender)
    }

    /**
     * Quiet hours hide a delivery unless the briefing says always interrupt or an interrupt rule
     * matched the app that posted a notification.
     */
    fun quietDeliveryBlocked(
        inQuietHours: Boolean,
        alwaysInterrupt: Boolean,
        interruptMatched: Boolean,
    ): Boolean = inQuietHours && !alwaysInterrupt && !interruptMatched

    /**
     * The rule list with [rule] appended, or null at [MAX_RULES]. Insertion order is the tie-breaker
     * between equally specific rules, so an existing list is never reordered.
     */
    fun appended(rules: List<NotificationRule>, rule: NotificationRule): List<NotificationRule>? {
        if (rules.size >= MAX_RULES) return null
        val normalized = normalize(rule) ?: return null
        return rules + normalized
    }

    fun normalize(rule: NotificationRule): NotificationRule? {
        val packageName = rule.packageName.trim()
        if (packageName.isEmpty()) return null
        return NotificationRule(
            packageName = packageName,
            sender = rule.sender.trim(),
            mode = rule.mode,
            note = rule.note.trim(),
        )
    }
}

/**
 * Rules in SharedPreferences (`jude_notification_rules`), one JSON array. Rules live only on the
 * phone: there is no backend copy and no schema to negotiate.
 */
class NotificationRules(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .also { LocalJson.ensureVersion(it, PREFS, NotificationRulesJson.SCHEMA_VERSION) }

    @Synchronized
    fun all(): List<NotificationRule> =
        NotificationRulesJson.decode(prefs.getString(NotificationRulesJson.KEY, null))

    /** False when the phone already holds [NotificationRuleMatch.MAX_RULES]. */
    @Synchronized
    fun add(rule: NotificationRule): Boolean {
        val next = NotificationRuleMatch.appended(all(), rule) ?: return false
        save(next)
        return true
    }

    /** By list position, which is also the order the screen shows. Unknown indexes are ignored. */
    @Synchronized
    fun update(index: Int, rule: NotificationRule): Boolean {
        val current = all()
        if (index !in current.indices) return false
        val normalized = NotificationRuleMatch.normalize(rule) ?: return false
        save(current.toMutableList().apply { this[index] = normalized })
        return true
    }

    @Synchronized
    fun remove(index: Int): Boolean {
        val current = all()
        if (index !in current.indices) return false
        save(current.filterIndexed { position, _ -> position != index })
        return true
    }

    fun mode(packageName: String, sender: String? = null): NotificationRuleMode =
        NotificationRuleMatch.mode(all(), packageName, sender)

    fun isMuted(packageName: String, sender: String? = null): Boolean =
        mode(packageName, sender) == NotificationRuleMode.MUTE

    fun interrupts(packageName: String, sender: String? = null): Boolean =
        mode(packageName, sender) == NotificationRuleMode.INTERRUPT

    private fun save(rules: List<NotificationRule>) {
        prefs.edit { putString(NotificationRulesJson.KEY, NotificationRulesJson.encode(rules)) }
    }

    private companion object {
        const val PREFS = "jude_notification_rules"
    }
}
