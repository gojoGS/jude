package dev.jude.assistant.di

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.OutboxRepository

/**
 * Entry point for the app's static call sites.
 *
 * Broadcast receivers, the alarm scheduler, and the outbox pass have no injected constructor, so
 * they ask Hilt for the same singletons the screens use. This keeps one database connection and
 * one queue for the whole process.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface DataEntryPoint {

    fun conversations(): ConversationRepository

    fun outbox(): OutboxRepository
}
