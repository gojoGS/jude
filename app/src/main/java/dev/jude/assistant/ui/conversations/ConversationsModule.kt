package dev.jude.assistant.ui.conversations

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds the history screen's two feature-local gateways for Hilt. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class ConversationsModule {

    @Binds
    abstract fun chatsGateway(impl: ChatsGatewayImpl): ChatsGateway

    @Binds
    abstract fun knowledgeGateway(impl: KnowledgeGatewayImpl): KnowledgeGateway

    @Binds
    abstract fun remindersGateway(impl: RemindersGatewayImpl): RemindersGateway
}
