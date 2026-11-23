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
import java.util.Locale

class ConversationAdapter : ListAdapter<Message, RecyclerView.ViewHolder>(DIFF) {

    /** Chips the user opened, keyed by message id so a rebind keeps the expanded state. */
    private val expandedChips = mutableSetOf<Long>()

    /** Attachment badges the user opened, same idea. */
    private val expandedAttachments = mutableSetOf<Long>()

    /** Set by the Activity: downloads (if needed) and opens the stored copy. */
    var onOpenAttachment: ((AttachmentMeta) -> Unit)? = null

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
                val attachment = message.attachment
                holder.binding.text.text = message.text
                holder.binding.text.visibility = if (message.text.isBlank()) View.GONE else View.VISIBLE
                holder.binding.attachmentOpen.setOnClickListener(null)
                if (attachment == null) {
                    holder.binding.attachmentRow.visibility = View.GONE
                    holder.binding.attachmentDetail.visibility = View.GONE
                    holder.binding.attachmentOpen.visibility = View.GONE
                } else {
                    val expanded = message.id in expandedAttachments
                    val hasStoredCopy = AttachmentCache.isValidId(attachment.id)
                    holder.binding.attachmentRow.visibility = View.VISIBLE
                    holder.binding.attachmentText.text = "Attached · ${attachment.name}"
                    holder.binding.attachmentExpand.rotation = if (expanded) 180f else 0f
                    holder.binding.attachmentDetail.text =
                        attachmentDetail(attachment, hasStoredCopy)
                    holder.binding.attachmentDetail.visibility =
                        if (expanded) View.VISIBLE else View.GONE
                    holder.binding.attachmentOpen.visibility =
                        if (expanded && hasStoredCopy) View.VISIBLE else View.GONE
                    holder.binding.attachmentOpen.setOnClickListener {
                        onOpenAttachment?.invoke(attachment)
                    }
                    holder.binding.attachmentRow.setOnClickListener {
                        if (!expandedAttachments.add(message.id)) expandedAttachments.remove(message.id)
                        val position = holder.bindingAdapterPosition
                        if (position != RecyclerView.NO_POSITION) notifyItemChanged(position)
                    }
                }
            }
            is AssistantHolder -> holder.binding.text.text = message.text
            is ActionHolder -> {
                val chip = message.chip ?: return
                val context = holder.binding.root.context
                val detail = chip.detail?.takeIf { !it.isEmpty() }
                val expanded = detail != null && message.id in expandedChips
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
                holder.binding.chip.setBackgroundResource(
                    if (expanded) R.drawable.bg_action_badge else R.drawable.bg_action_chip,
                )
                val chipParams = holder.binding.chip.layoutParams
                val chipWidth =
                    if (expanded) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
                if (chipParams.width != chipWidth) {
                    chipParams.width = chipWidth
                    holder.binding.chip.layoutParams = chipParams
                }
                holder.binding.expand.visibility = if (detail == null) View.GONE else View.VISIBLE
                holder.binding.expand.rotation = if (expanded) 180f else 0f
                holder.binding.detail.visibility = if (expanded) View.VISIBLE else View.GONE
                if (expanded && detail != null) {
                    holder.binding.detailKind.visibility =
                        if (detail.kind.isBlank()) View.GONE else View.VISIBLE
                    holder.binding.detailKind.text = detail.kind.uppercase(Locale.getDefault())
                    holder.binding.detailSummary.visibility =
                        if (detail.summary.isBlank()) View.GONE else View.VISIBLE
                    holder.binding.detailSummary.text = detail.summary
                    DetailViews.renderFields(holder.binding.detailFields, detail.fields)
                    holder.binding.detailNote.visibility =
                        if (detail.note.isBlank()) View.GONE else View.VISIBLE
                    holder.binding.detailNoteText.text = detail.note
                }
                holder.binding.chip.isClickable = detail != null
                holder.binding.chip.isFocusable = detail != null
                holder.binding.chip.setOnClickListener {
                    if (detail == null) return@setOnClickListener
                    if (!expandedChips.add(message.id)) expandedChips.remove(message.id)
                    val position = holder.bindingAdapterPosition
                    if (position != RecyclerView.NO_POSITION) notifyItemChanged(position)
                }
            }
        }
    }

    private class UserHolder(val binding: ItemMessageUserBinding) :
        RecyclerView.ViewHolder(binding.root)

    private fun attachmentDetail(attachment: AttachmentMeta, hasStoredCopy: Boolean): String {
        val facts = mutableListOf("File · ${attachment.name}")
        if (!attachment.mime.isNullOrBlank()) facts += "Type · ${attachment.mime}"
        if (attachment.size > 0L) facts += "Size · ${attachmentSize(attachment.size)}"
        facts += if (hasStoredCopy) {
            "Stored on the Jude backend; not kept on this phone."
        } else {
            "No stored copy of this file is available."
        }
        return facts.joinToString("\n")
    }

    private fun attachmentSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L ->
            String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "${bytes / 1024} KB"
        else -> "$bytes B"
    }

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
