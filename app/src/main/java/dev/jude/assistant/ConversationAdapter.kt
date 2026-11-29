package dev.jude.assistant

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.jude.assistant.databinding.ItemActionChipBinding
import dev.jude.assistant.databinding.ItemCardRowBinding
import dev.jude.assistant.databinding.ItemMessageAssistantBinding
import dev.jude.assistant.databinding.ItemMessageUserBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ConversationAdapter(private val skin: JudeSkin) : ListAdapter<Message, RecyclerView.ViewHolder>(DIFF) {

    /** Chips the user opened, keyed by message id so a rebind keeps the expanded state. */
    private val expandedChips = mutableSetOf<Long>()

    /** Attachment badges the user opened, same idea. */
    private val expandedAttachments = mutableSetOf<Long>()

    /** Set by the Activity: downloads (if needed) and opens the stored copy. */
    var onOpenAttachment: ((AttachmentMeta) -> Unit)? = null

    /** Set by the Activity: resends the user turn that produced this assistant bubble. */
    var onRegenerate: ((Long) -> Unit)? = null

    /** Set by the Activity: opens an earlier conversation linked from a chip. */
    var onOpenConversation: ((String) -> Unit)? = null

    /** Set by the Activity: retries a definitively failed queued turn. */
    var onOutboxRetry: ((String) -> Unit)? = null

    /** Set by the Activity: removes a waiting or failed queued turn. */
    var onOutboxCancel: ((String) -> Unit)? = null

    /** Set by the Activity: cancels a running phone timer named by a card. */
    var onCancelTimer: ((Long) -> Unit)? = null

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
                holder.binding.text.typeface = skin.type.body
                holder.binding.text.setTextColor(skin.palette.userText)
                holder.binding.text.background = skin.bubbleUser()
                holder.binding.attachmentRow.background = skin.partial()
                holder.binding.attachmentText.typeface = skin.type.ui
                holder.binding.attachmentText.setTextColor(skin.palette.textSecondary)
                holder.binding.attachmentDetail.typeface = skin.type.body
                holder.binding.attachmentDetail.setTextColor(skin.palette.textSecondary)
                holder.binding.attachmentOpen.typeface = skin.type.ui
                holder.binding.attachmentOpen.setTextColor(skin.palette.link)
                holder.binding.attachmentExpand.imageTintList =
                    android.content.res.ColorStateList.valueOf(skin.palette.textMuted)
                bindOutbox(holder, message, skin)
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
                    val context = holder.binding.root.context
                    holder.binding.attachmentRow.visibility = View.VISIBLE
                    holder.binding.attachmentText.text =
                        context.getString(R.string.attachment_badge, attachment.name)
                    holder.binding.attachmentExpand.rotation = if (expanded) 180f else 0f
                    holder.binding.attachmentDetail.text =
                        attachmentDetail(context, attachment, hasStoredCopy)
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
            is AssistantHolder -> {
                holder.binding.text.text = message.text
                holder.binding.text.typeface = skin.type.body
                holder.binding.text.setTextColor(skin.palette.textPrimary)
                holder.binding.text.background = skin.bubbleAssistant()
                holder.binding.text.visibility = if (message.text.isBlank()) View.GONE else View.VISIBLE
                bindCard(holder, message)
            }
            is ActionHolder -> {
                val chip = message.chip ?: return
                holder.animator?.let {
                    holder.animator = null
                    it.cancel()
                }
                holder.binding.expand.animate().cancel()
                val context = holder.binding.root.context
                val detail = chip.detail?.takeIf { !it.isEmpty() }
                val link = chip.conversationId?.takeIf { it.isNotBlank() }
                val expandable = detail != null && link == null
                val expanded = expandable && message.id in expandedChips
                holder.binding.text.text = chip.text
                holder.binding.text.typeface = skin.type.body
                holder.binding.text.setTextColor(
                    if (chip.ok) skin.palette.textSecondary else skin.palette.danger,
                )
                holder.binding.dot.background = skin.dot(
                    if (chip.ok) skin.palette.accentAlt else skin.palette.danger,
                )
                holder.binding.expand.imageTintList =
                    android.content.res.ColorStateList.valueOf(skin.palette.textMuted)
                holder.binding.detailKind.typeface = skin.type.ui
                holder.binding.detailKind.setTextColor(skin.palette.textMuted)
                holder.binding.detailSummary.typeface = skin.type.body
                holder.binding.detailSummary.setTextColor(skin.palette.textSecondary)
                holder.binding.detailNoteText.typeface = skin.type.body
                holder.binding.detailNoteText.setTextColor(skin.palette.textMuted)
                holder.binding.expand.visibility = if (expandable) View.VISIBLE else View.GONE
                holder.binding.expand.rotation = if (expanded) 180f else 0f
                if (expanded && detail != null) bindDetail(holder, detail)
                applyChipState(holder, expanded)
                holder.binding.chip.isClickable = expandable || link != null
                holder.binding.chip.isFocusable = expandable || link != null
                holder.binding.chip.setOnClickListener {
                    if (link != null) {
                        onOpenConversation?.invoke(link)
                        return@setOnClickListener
                    }
                    if (detail == null) return@setOnClickListener
                    toggleChip(holder, message.id, detail)
                }
            }
        }
    }

    private fun bindOutbox(holder: UserHolder, message: Message, skin: JudeSkin) {
        val binding = holder.binding
        val delivery = message.delivery
        val context = binding.root.context
        binding.outboxStatus.typeface = skin.type.ui
        binding.outboxStatus.setTextColor(
            if (delivery == MessageDelivery.FAILED) skin.palette.danger else skin.palette.textMuted,
        )
        binding.outboxRetry.typeface = skin.type.ui
        binding.outboxRetry.setTextColor(skin.palette.link)
        binding.outboxCancel.typeface = skin.type.ui
        binding.outboxCancel.setTextColor(skin.palette.link)
        binding.outboxRetry.setOnClickListener(null)
        binding.outboxCancel.setOnClickListener(null)
        if (delivery == null) {
            binding.outboxRow.visibility = View.GONE
            return
        }
        val requestId = message.requestId
        binding.outboxRow.visibility = View.VISIBLE
        binding.outboxStatus.text = when (delivery) {
            MessageDelivery.WAITING -> context.getString(R.string.outbox_waiting)
            MessageDelivery.FAILED -> context.getString(
                R.string.outbox_failed,
                message.deliveryError?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.outbox_failed_reason),
            )
            MessageDelivery.NOT_SENT -> context.getString(R.string.outbox_not_sent)
        }
        binding.outboxRetry.visibility = if (
            delivery == MessageDelivery.FAILED && !requestId.isNullOrBlank()
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }
        binding.outboxCancel.visibility = if (
            delivery != MessageDelivery.NOT_SENT && !requestId.isNullOrBlank()
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }
        if (requestId.isNullOrBlank()) return
        binding.outboxRetry.setOnClickListener { onOutboxRetry?.invoke(requestId) }
        binding.outboxCancel.setOnClickListener { onOutboxCancel?.invoke(requestId) }
    }

    private fun bindDetail(holder: ActionHolder, detail: ActionDetail) {
        val binding = holder.binding
        binding.detailKind.visibility =
            if (detail.kind.isBlank()) View.GONE else View.VISIBLE
        binding.detailKind.text = detail.kind.uppercase(Locale.getDefault())
        binding.detailSummary.visibility =
            if (detail.summary.isBlank()) View.GONE else View.VISIBLE
        binding.detailSummary.text = detail.summary
        DetailViews.renderFields(binding.detailFields, detail.fields)
        binding.detailNote.visibility =
            if (detail.note.isBlank()) View.GONE else View.VISIBLE
        binding.detailNoteText.text = detail.note
    }

    private fun applyChipState(holder: ActionHolder, expanded: Boolean) {
        val binding = holder.binding
        binding.detail.visibility = if (expanded) View.VISIBLE else View.GONE
        binding.detail.alpha = 1f
        binding.detail.layoutParams = binding.detail.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        binding.chip.background = skin.chip(expanded)
        binding.chip.layoutParams = binding.chip.layoutParams.apply {
            width = if (expanded) {
                ViewGroup.LayoutParams.MATCH_PARENT
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
    }

    /**
     * Expands the detail inside the badge itself: the chip grows to the available width and its
     * detail height animates from zero. Collapsing reverses the same motion, so the surrounding
     * transcript scrolls with the badge instead of jumping.
     */
    private fun toggleChip(
        holder: ActionHolder,
        messageId: Long,
        detail: ActionDetail,
    ) {
        val binding = holder.binding
        val expanding = messageId !in expandedChips
        if (expanding) expandedChips.add(messageId) else expandedChips.remove(messageId)

        holder.animator?.let {
            holder.animator = null
            it.cancel()
        }
        if (expanding) bindDetail(holder, detail)

        val targetWidth: Int
        val targetHeight: Int
        if (expanding) {
            binding.chip.background = skin.chip(true)
            binding.detail.visibility = View.VISIBLE
            binding.detail.alpha = 0f
            targetWidth = binding.root.width.coerceAtLeast(binding.chip.width)
            val innerWidth = (
                targetWidth - binding.chip.paddingStart - binding.chip.paddingEnd
                ).coerceAtLeast(1)
            binding.detail.measure(
                View.MeasureSpec.makeMeasureSpec(innerWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            targetHeight = binding.detail.measuredHeight
        } else {
            targetWidth = collapsedChipWidth(holder)
            targetHeight = 0
        }

        val startWidth = binding.chip.width
        val startHeight = binding.detail.height
        val startAlpha = binding.detail.alpha
        val targetAlpha = if (expanding) 1f else 0f

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (expanding) 220L else 160L
            interpolator = if (expanding) DecelerateInterpolator() else AccelerateInterpolator()
            addUpdateListener { animation ->
                val fraction = animation.animatedFraction
                binding.detail.layoutParams = binding.detail.layoutParams.apply {
                    height = (startHeight + (targetHeight - startHeight) * fraction).toInt()
                }
                binding.detail.alpha = startAlpha + (targetAlpha - startAlpha) * fraction
                binding.chip.layoutParams = binding.chip.layoutParams.apply {
                    width = (startWidth + (targetWidth - startWidth) * fraction).toInt()
                }
                binding.chip.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animation !== holder.animator) return
                    binding.detail.layoutParams = binding.detail.layoutParams.apply {
                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                    binding.detail.alpha = 1f
                    if (expanding) {
                        binding.chip.layoutParams = binding.chip.layoutParams.apply {
                            width = ViewGroup.LayoutParams.MATCH_PARENT
                        }
                    } else {
                        binding.detail.visibility = View.GONE
                        binding.chip.layoutParams = binding.chip.layoutParams.apply {
                            width = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        binding.chip.background = skin.chip(false)
                    }
                    binding.chip.requestLayout()
                }
            })
        }
        holder.animator = animator
        binding.expand.animate()
            .rotation(if (expanding) 180f else 0f)
            .setDuration(animator.duration)
            .start()
        animator.start()
    }

    /** Natural width of the collapsed pill, measured from its header row. */
    private fun collapsedChipWidth(holder: ActionHolder): Int {
        val binding = holder.binding
        binding.header.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val padding = binding.chip.paddingStart + binding.chip.paddingEnd
        return (binding.header.measuredWidth + padding)
            .coerceAtMost(binding.root.width.coerceAtLeast(binding.chip.width))
    }

    // ------------------------------------------------------------------ cards

    /**
     * Draws a card above the reply text. Presentation only: nothing here changes what is spoken.
     * A running timer ticks in place until it ends or the row is recycled.
     */
    private fun bindCard(holder: AssistantHolder, message: Message) {
        val card = message.card
        val binding = holder.binding
        holder.stopTicker()
        if (card == null || card.items.isEmpty()) {
            binding.card.visibility = View.GONE
            return
        }
        val context = binding.root.context
        binding.card.visibility = View.VISIBLE
        binding.card.background = skin.card()
        binding.cardTitle.typeface = skin.type.ui
        binding.cardTitle.setTextColor(skin.palette.textSecondary)
        binding.cardTitle.text = cardHeading(context, card)
        binding.cardCancel.typeface = skin.type.ui
        binding.cardCancel.setTextColor(skin.palette.accentAlt)

        binding.cardRows.removeAllViews()
        val inflater = LayoutInflater.from(context)
        var timerMeta: TextView? = null
        for (item in card.items) {
            val row = ItemCardRowBinding.inflate(inflater, binding.cardRows, false)
            row.rowTitle.typeface = skin.type.body
            row.rowTitle.setTextColor(skin.palette.textPrimary)
            row.rowTitle.text = if (card.kind == TranscriptCard.WEATHER) {
                shortDate(item.title).ifEmpty { item.title }
            } else {
                item.title.ifEmpty { defaultRowTitle(context, card.kind) }
            }
            if (item.done) {
                row.rowTitle.paintFlags = row.rowTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                row.rowTitle.setTextColor(skin.palette.textMuted)
            }
            row.rowMeta.typeface = skin.type.ui
            row.rowMeta.setTextColor(skin.palette.textSecondary)
            row.rowMeta.text = item.meta.ifEmpty { rowTime(card.kind, item) }
            row.rowDetail.typeface = skin.type.body
            row.rowDetail.setTextColor(skin.palette.textSecondary)
            val detail = item.detail
            row.rowDetail.text = detail
            row.rowDetail.visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
            binding.cardRows.addView(row.root)
            if (card.kind == TranscriptCard.TIMER && timerMeta == null) timerMeta = row.rowMeta
        }
        binding.cardNote.typeface = skin.type.body
        binding.cardNote.setTextColor(skin.palette.textMuted)
        binding.cardNote.text = card.note
        binding.cardNote.visibility = if (card.note.isBlank()) View.GONE else View.VISIBLE

        val timerEnd = card.items.firstOrNull()?.endsAt ?: 0L
        val running = card.kind == TranscriptCard.TIMER &&
            timerEnd > System.currentTimeMillis() &&
            timerMeta != null
        binding.cardCancel.visibility = if (running && card.refId > 0) View.VISIBLE else View.GONE
        binding.cardCancel.setOnClickListener {
            holder.stopTicker()
            binding.cardCancel.visibility = View.GONE
            onCancelTimer?.invoke(card.refId)
        }
        if (running) holder.startTicker(timerEnd, timerMeta ?: return, binding.cardCancel)
    }

    private fun cardHeading(context: Context, card: TranscriptCard): String = when (card.kind) {
        TranscriptCard.TIMER -> context.getString(R.string.card_timer)
        TranscriptCard.ALARM -> context.getString(R.string.card_alarm)
        TranscriptCard.REMINDERS -> context.getString(R.string.card_reminders)
        TranscriptCard.EVENTS -> context.getString(R.string.card_calendar)
        TranscriptCard.LIST -> card.title.ifEmpty { context.getString(R.string.card_list) }
        TranscriptCard.WEATHER -> card.title.ifEmpty { context.getString(R.string.card_weather) }
            .let { place ->
                if (place == context.getString(R.string.card_weather)) {
                    place
                } else {
                    context.getString(R.string.card_weather_place, place)
                }
            }
        else -> card.title
    }

    private fun defaultRowTitle(context: Context, kind: String): String = when (kind) {
        TranscriptCard.TIMER -> context.getString(R.string.card_timer)
        TranscriptCard.ALARM -> context.getString(R.string.card_alarm)
        else -> ""
    }

    /** Phone-formatted time; the backend sends epoch millis and never a local clock string. */
    private fun rowTime(kind: String, item: TranscriptCardItem): String {
        val start = item.startsAt
        val end = item.endsAt
        return when (kind) {
            TranscriptCard.EVENTS -> when {
                start > 0L && end > start -> "${clock(start)}–${clock(end)}"
                start > 0L -> clock(start)
                else -> ""
            }
            TranscriptCard.ALARM -> if (start > 0L) clock(start) else ""
            else -> ""
        }
    }

    private fun clock(epochMillis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMillis))

    /** `2026-11-29` from the forecast becomes a short localized weekday and date. */
    private fun shortDate(iso: String): String = runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso) ?: return@runCatching ""
        SimpleDateFormat("EEE d", Locale.getDefault()).format(parsed)
    }.getOrDefault("")

    private fun remaining(ms: Long): String {
        val seconds = ((ms + 999L) / 1000L).coerceAtLeast(0L)
        return if (seconds >= 3600L) {
            String.format(
                Locale.getDefault(),
                "%d:%02d:%02d",
                seconds / 3600L,
                (seconds % 3600L) / 60L,
                seconds % 60L,
            )
        } else {
            String.format(Locale.getDefault(), "%d:%02d", seconds / 60L, seconds % 60L)
        }
    }

    private inner class UserHolder(val binding: ItemMessageUserBinding) :
        RecyclerView.ViewHolder(binding.root) {
        init {
            MessageCopy.install(binding.text)
        }
    }

    private fun attachmentDetail(
        context: Context,
        attachment: AttachmentMeta,
        hasStoredCopy: Boolean,
    ): String {
        val facts = mutableListOf(context.getString(R.string.attachment_fact_file, attachment.name))
        if (!attachment.mime.isNullOrBlank()) {
            facts += context.getString(R.string.attachment_fact_type, attachment.mime)
        }
        if (attachment.size > 0L) {
            val size = attachmentSize(context, attachment.size)
            facts += context.getString(R.string.attachment_fact_size, size)
        }
        facts += context.getString(
            if (hasStoredCopy) {
                R.string.attachment_stored_note
            } else {
                R.string.attachment_missing_note
            },
        )
        return facts.joinToString("\n")
    }

    private fun attachmentSize(context: Context, bytes: Long): String = when {
        bytes >= 1024L * 1024L -> context.getString(
            R.string.file_size_mb,
            String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0)),
        )
        bytes >= 1024L -> context.getString(R.string.file_size_kb, bytes / 1024)
        else -> context.getString(R.string.file_size_b, bytes)
    }

    private inner class AssistantHolder(val binding: ItemMessageAssistantBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private var ticker: Runnable? = null

        fun stopTicker() {
            ticker?.let(binding.root::removeCallbacks)
            ticker = null
        }

        /** One countdown tick per second while the card is bound and the timer still runs. */
        fun startTicker(
            endAt: Long,
            meta: TextView,
            cancel: TextView,
        ) {
            val context = binding.root.context
            val tick = object : Runnable {
                override fun run() {
                    val left = endAt - System.currentTimeMillis()
                    if (left <= 0L) {
                        meta.text = context.getString(R.string.card_timer_done)
                        cancel.visibility = View.GONE
                        stopTicker()
                    } else {
                        meta.text = context.getString(R.string.card_timer_left, remaining(left))
                        binding.root.postDelayed(this, 1000L)
                    }
                }
            }
            ticker = tick
            binding.root.post(tick)
        }

        init {
            MessageCopy.install(binding.text) {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onRegenerate?.invoke(getItem(position).id)
            }
            // The text itself keeps long-press selection; the bubble's edges are a direct gesture.
            binding.root.setOnLongClickListener {
                val position = bindingAdapterPosition
                val callback = onRegenerate
                if (position == RecyclerView.NO_POSITION || callback == null) {
                    false
                } else {
                    callback(getItem(position).id)
                    true
                }
            }
        }
    }

    private inner class ActionHolder(val binding: ItemActionChipBinding) :
        RecyclerView.ViewHolder(binding.root) {
        var animator: ValueAnimator? = null
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is ActionHolder) {
            holder.animator?.let {
                holder.animator = null
                it.cancel()
            }
        }
        if (holder is AssistantHolder) holder.stopTicker()
        super.onViewRecycled(holder)
    }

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

