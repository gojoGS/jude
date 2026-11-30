package dev.jude.assistant.conversation

import android.content.ClipData
import android.content.ClipboardManager
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.TextView
import android.widget.Toast
import dev.jude.assistant.R

/**
 * Adds message actions to the text selection menu of a bubble, so the whole stored message can be
 * copied and an assistant reply can be regenerated while normal selection handles keep working.
 */
object MessageCopy {
    private const val COPY_MESSAGE_ITEM = 1
    private const val REGENERATE_ITEM = 2

    fun install(textView: TextView, onRegenerate: (() -> Unit)? = null) {
        textView.customSelectionActionModeCallback = object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(
                    Menu.NONE,
                    COPY_MESSAGE_ITEM,
                    Menu.NONE,
                    textView.context.getString(R.string.copy_message),
                )
                if (onRegenerate != null) {
                    menu.add(Menu.NONE, REGENERATE_ITEM, Menu.NONE, "Regenerate reply")
                }
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    COPY_MESSAGE_ITEM -> {
                        val message = textView.text?.toString().orEmpty()
                        if (message.isEmpty()) return false
                        val clipboard =
                            textView.context.getSystemService(ClipboardManager::class.java)
                                ?: return false
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText(
                                textView.context.getString(R.string.copy_message),
                                message,
                            ),
                        )
                        Toast.makeText(
                            textView.context,
                            R.string.message_copied,
                            Toast.LENGTH_SHORT,
                        ).show()
                        mode.finish()
                        return true
                    }
                    REGENERATE_ITEM -> {
                        onRegenerate?.invoke()
                        mode.finish()
                        return true
                    }
                    else -> return false
                }
            }

            override fun onDestroyActionMode(mode: ActionMode) = Unit
        }
    }
}
