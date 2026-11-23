package dev.jude.assistant

import android.content.ClipData
import android.content.ClipboardManager
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import android.widget.Toast

/**
 * Adds a "Copy message" item to the text selection menu of a bubble, so the whole stored
 * message can be copied while normal selection handles keep working.
 */
object MessageCopy {
    private const val COPY_MESSAGE_ITEM = 1

    fun install(textView: TextView) {
        textView.customSelectionActionModeCallback = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(
                    Menu.NONE,
                    COPY_MESSAGE_ITEM,
                    Menu.NONE,
                    textView.context.getString(R.string.copy_message),
                )
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId != COPY_MESSAGE_ITEM) return false
                val message = textView.text?.toString().orEmpty()
                if (message.isEmpty()) return false
                val clipboard =
                    textView.context.getSystemService(ClipboardManager::class.java) ?: return false
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        textView.context.getString(R.string.copy_message),
                        message,
                    ),
                )
                Toast.makeText(textView.context, R.string.message_copied, Toast.LENGTH_SHORT)
                    .show()
                mode.finish()
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) = Unit
        }
    }
}
