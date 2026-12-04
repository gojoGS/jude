package dev.jude.contracts

import kotlinx.serialization.Serializable

/**
 * One reminder or task as the phone stores it, mirrored on the backend so a reinstall can restore
 * it. Timers and alarms stay on the phone; only tasks take part in the mirror.
 */
@Serializable
data class ReminderRecord(
    val id: Long = 0L,
    val kind: String = "task",
    val triggerAt: Long = 0L,
    val label: String = "",
    val note: String = "",
    val days: List<Int> = emptyList(),
    val hour: Int = -1,
    val minute: Int = -1,
    val done: Boolean = false,
    val completedAt: Long = 0L,
    val lastFiredAt: Long = 0L,
    val createdAt: Long = 0L,
)

/** The durable copy the backend keeps; [updatedAt] is when the server last wrote it. */
@Serializable
data class RemindersResponse(
    val reminders: List<ReminderRecord> = emptyList(),
    val updatedAt: Long = 0L,
)

/** A whole replacement, so a delete is just an absence from the list. */
@Serializable
data class RemindersUpdate(
    val reminders: List<ReminderRecord> = emptyList(),
)
