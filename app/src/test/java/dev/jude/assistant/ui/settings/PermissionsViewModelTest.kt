package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.data.SettingsRepository
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PermissionsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository
    private lateinit var data: ActionPermissionData

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_actions", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
        data = ActionPermissionData(context)
    }

    @Test
    fun `master switches use the repository and tool switches use the local store`() {
        val viewModel = PermissionsViewModel(repository, data)
        viewModel.setActionsEnabled(false)
        viewModel.setBackgroundEnabled(false)
        viewModel.setToolEnabled("set_timer", false)

        assertFalse(repository.actionsEnabled())
        assertFalse(repository.backgroundEnabled())
        assertFalse(ActionSettings.isToolEnabled(context, "set_timer"))
    }
}
