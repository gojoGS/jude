package dev.jude.assistant.ui.rules

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.actions.AppLabel
import dev.jude.assistant.automation.NotificationRule
import dev.jude.assistant.automation.NotificationRules
import dev.jude.assistant.briefing.BriefingStore
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.platform.JudeNotificationListener
import java.util.Locale
import javax.inject.Inject

/** The rule list and its three writes, behind an interface so tests never open SharedPreferences. */
interface NotificationRuleStore {
    fun all(): List<NotificationRule>
    fun add(rule: NotificationRule): Boolean
    fun update(index: Int, rule: NotificationRule): Boolean
    fun remove(index: Int): Boolean
}

class StoredNotificationRules @Inject constructor(
    @ApplicationContext context: Context,
) : NotificationRuleStore {

    private val store = NotificationRules(context)

    override fun all(): List<NotificationRule> = store.all()

    override fun add(rule: NotificationRule): Boolean = store.add(rule)

    override fun update(index: Int, rule: NotificationRule): Boolean = store.update(index, rule)

    override fun remove(index: Int): Boolean = store.remove(index)
}

data class RuleAppChoice(val label: String, val packageName: String)

/**
 * The app picker's source and order are part of the screen's behavior: rules already on the phone
 * first, then apps posting a notification now, then installed launcher apps, sorted by label.
 */
interface RuleAppSource {
    fun choices(existingPackages: List<String>): List<RuleAppChoice>
    fun label(packageName: String): String
}

class InstalledRuleApps @Inject constructor(
    @ApplicationContext private val context: Context,
) : RuleAppSource {

    override fun choices(existingPackages: List<String>): List<RuleAppChoice> {
        val seen = LinkedHashMap<String, String>()
        existingPackages.forEach { packageName ->
            seen.putIfAbsent(packageName, AppLabel.of(context, packageName))
        }
        JudeNotificationListener.activeNotifications()?.forEach { notification ->
            seen.putIfAbsent(notification.packageName, AppLabel.of(context, notification.packageName))
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installed = runCatching {
            context.packageManager.queryIntentActivities(launcher, 0)
        }.getOrDefault(emptyList<ResolveInfo>())
        installed.forEach { info ->
            val activityInfo = info.activityInfo ?: return@forEach
            seen.putIfAbsent(activityInfo.packageName, info.loadLabel(context.packageManager).toString())
        }
        return seen
            .map { (packageName, label) -> RuleAppChoice(label = label, packageName = packageName) }
            .sortedBy { it.label.lowercase(Locale.US) }
    }

    override fun label(packageName: String): String = AppLabel.of(context, packageName)
}

/** Quiet hours live in the briefing store, which the rules screen only reads and links to. */
interface RuleQuietHours {
    fun startMinutes(): Int
    fun endMinutes(): Int
}

class StoredRuleQuietHours @Inject constructor(
    @ApplicationContext context: Context,
) : RuleQuietHours {

    private val store = BriefingStore(context)

    override fun startMinutes(): Int = store.quietStartMinutes()

    override fun endMinutes(): Int = store.quietEndMinutes()
}

/** Notification access decides whether the picker can see currently posted apps. */
interface RuleCapabilities {
    fun notificationAccess(): Boolean
}

class SystemRuleCapabilities @Inject constructor(
    @ApplicationContext private val context: Context,
) : RuleCapabilities {

    override fun notificationAccess(): Boolean = CapabilityState.notificationAccess(context)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class NotificationRulesModule {

    @Binds
    abstract fun notificationRuleStore(impl: StoredNotificationRules): NotificationRuleStore

    @Binds
    abstract fun ruleAppSource(impl: InstalledRuleApps): RuleAppSource

    @Binds
    abstract fun ruleQuietHours(impl: StoredRuleQuietHours): RuleQuietHours

    @Binds
    abstract fun ruleCapabilities(impl: SystemRuleCapabilities): RuleCapabilities
}
