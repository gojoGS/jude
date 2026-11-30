package dev.jude.assistant

import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.devices.DeviceActions
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `DeviceActions` needs a real `Context`, so dispatch cannot run on the JVM. What the compiler
 * cannot check is that no action is left without a handler, so this pins the group table: every
 * [PhoneAction] belongs to exactly one group, and `dispatch` switches on the group with no `else`
 * arm, so an action without a group fails here instead of quietly landing in another handler.
 */
class DeviceActionsDispatchTest {

    @Test
    fun `every phone action has exactly one dispatch group`() {
        val groups = DeviceActions.dispatchGroups
        assertEquals(
            "PhoneActions without a dispatch group",
            emptyList<PhoneAction>(),
            PhoneAction.entries.filterNot { it in groups },
        )
        assertEquals(
            "PhoneActions with more than one dispatch group",
            PhoneAction.entries.size,
            groups.size,
        )
    }

    @Test
    fun `only the confirmation prompt is bridged instead of executed`() {
        val bridged = DeviceActions.dispatchGroups
            .filterValues { it == DeviceActions.DispatchGroup.CONFIRMATION }
            .keys
        assertEquals(setOf(PhoneAction.REQUEST_CONFIRMATION), bridged)
    }
}
