package dev.jude.assistant.reminders

import android.content.Context
import androidx.core.content.edit
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendHttp
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ReminderRecord
import dev.jude.contracts.RemindersResponse
import dev.jude.contracts.RemindersUpdate
import java.util.concurrent.Executors
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Mirrors the phone's reminders and tasks on the backend so a reinstall can restore them.
 *
 * The phone stays the scheduler and the execution path for `reminder_add` and friends. Every local
 * write pushes the task list here, and the first launch after a reinstall pulls it back when the
 * local store is empty. A dirty marker makes a deliberate delete stick: an empty list that came
 * from the user is pushed instead of being replaced by the previous server copy.
 *
 * Timers and alarms never travel. They are short-lived, and a stale one firing after a restore
 * would be worse than losing it.
 */
object ReminderSync {

    private const val PREFS = "jude_reminder_sync"
    private const val KEY_DIRTY = "dirty"
    private const val KEY_REVISION = "revision"
    private const val KEY_LAST = "last"

    private val JSON = "application/json".toMediaType()

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-reminders").apply { isDaemon = true }
    }

    /** Called from [ReminderStore.save]; the network work runs on the sync thread. */
    fun pushAsync(context: Context, reminders: List<Reminder>) {
        val app = context.applicationContext
        val tasks = tasksOnly(reminders)
        val encoded = signature(tasks)
        val last = prefs(app).getString(KEY_LAST, null)
        // A timer save leaves the task list untouched; it must not make a fresh install dirty.
        if (encoded == last || (tasks.isEmpty() && last == null)) return
        val revision = markDirty(app)
        io.execute {
            runCatching { push(app, tasks, revision, encoded) }
        }
    }

    /** Pulls after a reinstall, or pushes the first local list after an upgrade. */
    fun sync(context: Context) {
        val app = context.applicationContext
        io.execute {
            runCatching { syncBlocking(app) }
        }
    }

    private fun syncBlocking(context: Context) {
        val connection = BackendConfig(context).connection.takeIf { it.isConfigured } ?: return
        val store = ReminderStore(context)
        val prefs = prefs(context)
        val revision = prefs.getInt(KEY_REVISION, 0)
        val dirty = prefs.getBoolean(KEY_DIRTY, false)
        val local = tasksOnly(store.all())
        val remote = fetch(connection).reminders
        when (val plan = planSync(local, remote, dirty)) {
            ReminderSyncPlan.None -> Unit
            ReminderSyncPlan.Push -> push(context, local, revision, signature(local))
            is ReminderSyncPlan.Pull -> {
                // A save while the request was in flight owns the store now; its own push wins.
                if (prefs.getInt(KEY_REVISION, 0) != revision || prefs.getBoolean(KEY_DIRTY, false)) {
                    return
                }
                store.replaceAll(plan.reminders)
                ReminderScheduler(context).rescheduleAll()
                prefs.edit {
                    putBoolean(KEY_DIRTY, false)
                    putString(KEY_LAST, signature(plan.reminders))
                }
            }
        }
    }

    private fun push(context: Context, reminders: List<Reminder>, revision: Int, encoded: String) {
        val connection = BackendConfig(context).connection.takeIf { it.isConfigured } ?: return
        val body = JudeJson.encodeToString(
            RemindersUpdate.serializer(),
            RemindersUpdate(reminders.map { it.toRecord() }),
        )
        val request = BackendHttp.request(connection, "/reminders")
            .put(body.toRequestBody(JSON))
            .build()
        BackendHttp.client(
            connection,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 10_000,
            writeTimeoutMs = 10_000,
            callTimeoutMs = 15_000,
        ).newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("backend HTTP ${response.code}")
        }
        // A save that happened while this request was in flight keeps the store dirty for its own
        // push; only the revision this request carried can clear the marker.
        val prefs = prefs(context)
        if (prefs.getInt(KEY_REVISION, 0) == revision) {
            prefs.edit {
                putBoolean(KEY_DIRTY, false)
                putString(KEY_LAST, encoded)
            }
        }
    }

    private fun signature(tasks: List<Reminder>): String = JudeJson.encodeToString(
        ListSerializer(ReminderRecord.serializer()),
        tasks.map { it.toRecord() },
    )

    private fun fetch(connection: BackendConnection): RemindersResponse {
        val request = BackendHttp.request(connection, "/reminders").get().build()
        return BackendHttp.client(
            connection,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 10_000,
            callTimeoutMs = 15_000,
        ).newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("backend HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            JudeJson.decodeFromString(RemindersResponse.serializer(), body)
        }
    }

    private fun markDirty(context: Context): Int {
        val prefs = prefs(context)
        val revision = prefs.getInt(KEY_REVISION, 0) + 1
        prefs.edit {
            putBoolean(KEY_DIRTY, true)
            putInt(KEY_REVISION, revision)
        }
        return revision
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** What a sync should do with the local and server lists. Pure so the cases stay testable. */
internal sealed interface ReminderSyncPlan {
    data object None : ReminderSyncPlan
    data object Push : ReminderSyncPlan
    data class Pull(val reminders: List<Reminder>) : ReminderSyncPlan
}

/**
 * A dirty local store always wins, including when it is empty because the user deleted everything.
 * Otherwise a non-empty local store is the newer one, and only an empty local store pulls the
 * server copy that survived a reinstall.
 */
internal fun planSync(
    local: List<Reminder>,
    remote: List<ReminderRecord>,
    dirty: Boolean,
): ReminderSyncPlan = when {
    dirty -> ReminderSyncPlan.Push
    local.isNotEmpty() -> ReminderSyncPlan.Push
    else -> {
        val restorable = remote.filter { it.kind == ReminderLogic.KIND_TASK }.map { it.toReminder() }
        if (restorable.isEmpty()) ReminderSyncPlan.None else ReminderSyncPlan.Pull(restorable)
    }
}

internal fun tasksOnly(reminders: List<Reminder>): List<Reminder> =
    reminders.filter { it.kind == ReminderLogic.KIND_TASK }

internal fun Reminder.toRecord(): ReminderRecord = ReminderRecord(
    id = id,
    kind = kind,
    triggerAt = triggerAt,
    label = label,
    note = note,
    days = days,
    hour = hour,
    minute = minute,
    done = done,
    completedAt = completedAt,
    lastFiredAt = lastFiredAt,
    createdAt = createdAt,
)

internal fun ReminderRecord.toReminder(): Reminder = Reminder(
    id = id,
    kind = kind,
    triggerAt = triggerAt,
    label = label,
    note = note,
    days = days,
    hour = hour,
    minute = minute,
    done = done,
    completedAt = completedAt,
    lastFiredAt = lastFiredAt,
    createdAt = createdAt,
)
