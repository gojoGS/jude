package dev.jude.assistant.ui.briefings

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.briefing.Briefing
import dev.jude.assistant.briefing.BriefingPolicy
import dev.jude.assistant.briefing.BriefingRun
import dev.jude.assistant.briefing.BriefingScheduler
import dev.jude.assistant.briefing.BriefingStore
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/**
 * The briefing store as the screen needs it. The real implementation wraps [BriefingStore]; the
 * seam keeps the ViewModel free of SharedPreferences and lets tests record writes.
 */
interface BriefingRepository {
    fun all(): List<Briefing>
    fun get(id: Long): Briefing?
    fun add(briefing: Briefing)
    fun update(briefing: Briefing)
    fun remove(id: Long)
    fun nextId(): Long
    fun enabled(): Boolean
    fun setEnabled(enabled: Boolean)
    fun quietStartMinutes(): Int
    fun quietEndMinutes(): Int
    fun setQuietHours(startMinutes: Int, endMinutes: Int)
    fun run(id: Long): BriefingRun?

    /** Keeps the pinned conversation title in step with a rename, as the activity did. */
    suspend fun renamePinnedConversation(id: Long, oldName: String, newName: String)
}

class BriefingStoreRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val conversations: dev.jude.assistant.data.ConversationRepository,
) : BriefingRepository {

    private val store = BriefingStore(context)

    override fun all(): List<Briefing> = store.all()

    override fun get(id: Long): Briefing? = store.get(id)

    override fun add(briefing: Briefing) = store.add(briefing)

    override fun update(briefing: Briefing) = store.update(briefing)

    override fun remove(id: Long) = store.remove(id)

    override fun nextId(): Long = store.nextId()

    override fun enabled(): Boolean = store.enabled()

    override fun setEnabled(enabled: Boolean) = store.setEnabled(enabled)

    override fun quietStartMinutes(): Int = store.quietStartMinutes()

    override fun quietEndMinutes(): Int = store.quietEndMinutes()

    override fun setQuietHours(startMinutes: Int, endMinutes: Int) =
        store.setQuietHours(startMinutes, endMinutes)

    override fun run(id: Long): BriefingRun? = store.run(id)

    override suspend fun renamePinnedConversation(id: Long, oldName: String, newName: String) {
        val conversationId = BriefingPolicy.conversationId(id)
        val stored = conversations.observe(conversationId).first() ?: return
        if (stored.titleOverride == BriefingPolicy.conversationTitle(oldName)) {
            conversations.setTitleOverride(
                conversationId,
                BriefingPolicy.conversationTitle(newName),
            )
        }
    }
}

/** Alarm scheduling, separated so a test can assert a save arms and a delete cancels. */
interface BriefingAlarms {
    fun scheduleNext(briefing: Briefing)
    fun cancel(id: Long)
    fun rescheduleAll()
    fun cancelAll()
}

class BriefingAlarmScheduler @Inject constructor(
    @ApplicationContext context: Context,
) : BriefingAlarms {

    private val scheduler = BriefingScheduler(context)

    override fun scheduleNext(briefing: Briefing) {
        scheduler.scheduleNext(briefing)
    }

    override fun cancel(id: Long) = scheduler.cancel(id)

    override fun rescheduleAll() = scheduler.rescheduleAll()

    override fun cancelAll() = scheduler.cancelAll()
}

/** Runtime checks the delivery section shows; Android is behind this seam. */
interface BriefingCapabilities {
    fun notificationsEnabled(): Boolean
    fun notificationsPermissionGranted(): Boolean
    fun exactAlarmsAllowed(): Boolean
}

class BriefingSystemCapabilities @Inject constructor(
    @ApplicationContext private val context: Context,
) : BriefingCapabilities {

    override fun notificationsEnabled(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    override fun notificationsPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    override fun exactAlarmsAllowed(): Boolean =
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() != false
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BriefingsModule {

    @Binds
    abstract fun briefingRepository(impl: BriefingStoreRepository): BriefingRepository

    @Binds
    abstract fun briefingAlarms(impl: BriefingAlarmScheduler): BriefingAlarms

    @Binds
    abstract fun briefingCapabilities(impl: BriefingSystemCapabilities): BriefingCapabilities
}
