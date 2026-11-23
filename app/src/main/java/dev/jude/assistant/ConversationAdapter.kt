package dev.jude.assistant

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.jude.assistant.databinding.ItemActionChipBinding
import dev.jude.assistant.databinding.ItemMessageAssistantBinding
import dev.jude.assistant.databinding.ItemMessageUserBinding

class ConversationAdapter : ListAdapter<Message, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int): Int {
        val message = getItem(position)
        return when {
            message.chip != null -> TYPE_ACTION
            message.fromUser -> TYPE_USER
            else -> TYPE_ASSISTANT
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_USER -> UserHolder(ItemMessageUserBinding.inflate(inflater, parent, false))
            TYPE_ACTION -> ActionHolder(ItemActionChipBinding.inflate(inflater, parent, false))
            else -> AssistantHolder(ItemMessageAssistantBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val message = getItem(position)
        when (holder) {
            is UserHolder -> {
                // An attachment-only turn still deserves a real bubble, so the file name becomes
                // the bubble text instead of an orphan label under an invisible bubble.
                val attachmentOnly = message.text.isBlank() && !message.attachment.isNullOrBlank()
                val displayText = if (attachmentOnly) {
                    "Attached · ${message.attachment}"
                } else {
                    message.text
                }
                holder.binding.text.text = displayText
                holder.binding.text.visibility = if (displayText.isBlank()) View.GONE else View.VISIBLE
                holder.binding.attachment.text = "Attached · ${message.attachment.orEmpty()}"
                holder.binding.attachment.visibility =
                    if (attachmentOnly || message.attachment.isNullOrBlank()) View.GONE else View.VISIBLE
            }
            is AssistantHolder -> holder.binding.text.text = message.text
            is ActionHolder -> {
                val chip = message.chip ?: return
                val context = holder.binding.root.context
                holder.binding.text.text = chip.text
                holder.binding.text.setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (chip.ok) R.color.text_secondary else R.color.danger,
                    ),
                )
                holder.binding.dot.setBackgroundResource(
                    if (chip.ok) R.drawable.bg_action_dot_ok else R.drawable.bg_action_dot_fail,
                )
            }
        }
    }

    private class UserHolder(val binding: ItemMessageUserBinding) :
        RecyclerView.ViewHolder(binding.root)

    private class AssistantHolder(val binding: ItemMessageAssistantBinding) :
        RecyclerView.ViewHolder(binding.root)

    private class ActionHolder(val binding: ItemActionChipBinding) :
        RecyclerView.ViewHolder(binding.root)

    companion object {
        private const val TYPE_USER = 1
        private const val TYPE_ASSISTANT = 2
        private const val TYPE_ACTION = 3

        private val DIFF = object : DiffUtil.ItemCallback<Message>() {
            override fun areItemsTheSame(oldItem: Message, newItem: Message): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Message, newItem: Message): Boolean =
                oldItem == newItem
        }
    }
}
