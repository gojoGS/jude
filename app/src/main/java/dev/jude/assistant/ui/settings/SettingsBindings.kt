package dev.jude.assistant.ui.settings

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds the feature's small data seams. Kept out of the shared di package on purpose. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SettingsBindings {

    @Binds
    abstract fun hubData(impl: StoreSettingsHubData): SettingsHubData

    @Binds
    abstract fun actionPermissionStore(impl: ActionPermissionData): ActionPermissionStore

    @Binds
    abstract fun screenAwarenessStore(impl: ScreenAwarenessData): ScreenAwarenessStore

    @Binds
    abstract fun connectionApi(impl: LiveConnectionApi): ConnectionApi

    @Binds
    abstract fun backendProber(impl: HttpBackendProber): BackendProber

    @Binds
    abstract fun voicePreview(impl: SonioxVoicePreview): VoicePreview
}
