package dev.jude.assistant.di

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.conversation.ConversationSync
import dev.jude.assistant.data.ConversationPusher
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.ConversationSettings
import dev.jude.assistant.data.RoomConversationRepository
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.data.db.ConversationDao
import dev.jude.assistant.data.db.JudeDatabase
import javax.inject.Singleton

/**
 * The Room database and its DAOs.
 *
 * The repositories, the merger, the sync client, and the legacy import all have `@Inject`
 * constructors, so they need no providers; this module only owns the database instance so every
 * consumer shares one connection pool.
 */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): JudeDatabase = JudeDatabase.build(context)

    @Provides
    fun conversationDao(database: JudeDatabase): ConversationDao = database.conversationDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {

    @Binds
    abstract fun conversationRepository(impl: RoomConversationRepository): ConversationRepository

    @Binds
    abstract fun conversationPusher(impl: ConversationSync): ConversationPusher

    @Binds
    abstract fun conversationSettings(impl: SettingsRepository): ConversationSettings
}
