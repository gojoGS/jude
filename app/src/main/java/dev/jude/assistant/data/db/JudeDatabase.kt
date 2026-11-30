package dev.jude.assistant.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The app's one structured store: transcripts, the selection pointer, and the offline queue.
 *
 * Schema snapshots are written to `app/schemas` by KSP; a shape change ships a `Migration` next to
 * the schema diff rather than clearing storage. Drafts stay in their own preference file (see
 * `ConversationDrafts`): they are keystroke-rate UI state and part of the phone backup, not
 * conversation history.
 */
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        AppStateEntity::class,
        OutboxEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class JudeDatabase : RoomDatabase() {

    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    abstract fun outboxDao(): OutboxDao

    companion object {
        const val NAME = "jude.db"

        fun build(context: Context): JudeDatabase =
            Room.databaseBuilder(context.applicationContext, JudeDatabase::class.java, NAME)
                .build()
    }
}
