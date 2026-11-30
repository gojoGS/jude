package dev.jude.assistant.voice

/**
 * Pure queue bookkeeping for spoken replies: FIFO order, prefetched-key handoff, activity flags,
 * and a generation that invalidates a TTS key fetch which finishes after a cancel.
 *
 * [SpeechQueue] owns the Soniox player and the Android callbacks; this class stays plain so the
 * start/cancel/stale-generation paths are covered by JUnit.
 */
internal class SpeechQueueState {

    data class Item(val text: String, val language: String, val explicit: Boolean)

    private val items = ArrayDeque<Item>()

    var active = false
        private set
    var keyFetching = false
        private set
    var prefetchedKey: String? = null
        private set

    /** Bumped per cancel so a key fetch that lands later cannot start a dropped sentence. */
    var generation = 0
        private set

    val size: Int get() = items.size

    fun isEmpty(): Boolean = items.isEmpty()

    fun add(item: Item) {
        items.addLast(item)
    }

    /**
     * A reply queued before the readback setting changed must not fetch a key or speak. Explicit
     * developer-test items ignore the setting.
     */
    fun dropIneligible(spokenEnabled: Boolean) {
        while (items.isNotEmpty() && !items.first().explicit && !spokenEnabled) {
            items.removeFirst()
        }
    }

    fun removeFirst(): Item? = if (items.isEmpty()) null else items.removeFirst()

    fun markKeyFetching() {
        keyFetching = true
    }

    fun keyFetchSettled() {
        keyFetching = false
    }

    fun prefetch(key: String) {
        keyFetching = false
        prefetchedKey = key
    }

    fun takePrefetched(): String? {
        val key = prefetchedKey
        prefetchedKey = null
        return key
    }

    fun markActive() {
        active = true
    }

    fun markIdle() {
        active = false
    }

    fun isCurrent(generation: Int): Boolean = generation == this.generation

    fun cancel() {
        items.clear()
        prefetchedKey = null
        keyFetching = false
        active = false
        generation++
    }
}

/**
 * Splits streamed reply text into speakable sentences at the same boundaries as before: `.`, `!`,
 * `?`, newline and ellipsis, with a minimum of two letters/digits. A fragment that is too short
 * stays buffered and merges with the text that follows.
 */
internal class SentenceBuffer {

    private companion object {
        /** A spoken sentence can end at any of these; the ellipsis counts as an end too. */
        const val SENTENCE_ENDS = ".!?\n…"
    }

    private val buffer = StringBuilder()

    /** Appends streamed text and returns the sentences that are now complete. */
    fun append(delta: String): List<String> = drain(force = false, delta = delta)

    /** Flushes the remaining tail when the reply ends. */
    fun finish(): List<String> = drain(force = true, delta = "")

    fun clear() {
        buffer.setLength(0)
    }

    private fun drain(force: Boolean, delta: String): List<String> {
        buffer.append(delta)
        val text = buffer.toString()
        val sentences = mutableListOf<String>()
        var start = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch in SENTENCE_ENDS) {
                val sentence = text.substring(start, i + 1).trim()
                if (sentence.count { it.isLetterOrDigit() } >= 2) {
                    sentences.add(sentence)
                    start = i + 1
                }
            }
        }
        val rest = text.substring(start)
        buffer.setLength(0)
        if (force) {
            if (rest.count { it.isLetterOrDigit() } >= 2) sentences.add(rest.trim())
        } else {
            buffer.append(rest)
        }
        return sentences
    }
}
