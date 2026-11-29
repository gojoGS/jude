package dev.jude.server

import dev.jude.contracts.NotesTools
import dev.jude.contracts.ToolOutcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** One durable note, keyed by its exact title. */
data class NoteEntry(
    val title: String,
    val body: String,
    val createdAt: String,
    val updatedAt: String,
)

/** One row on a named list. Nothing here is scheduled; done is only a crossed-off mark. */
data class ListItem(
    val id: Long,
    val listName: String,
    val text: String,
    val done: Boolean,
    val createdAt: String,
    val updatedAt: String,
)

/** A list name with the counts the user asks for: how many items are still undone. */
data class ListSummary(
    val name: String,
    val remaining: Int,
    val total: Int,
)

/** A new item, or the existing row when the same text is already on the list. */
data class ListAddResult(
    val item: ListItem,
    val added: Boolean,
)

/** Outcome of resolving a spoken item name against one list. */
internal sealed interface ItemMatch {
    data class One(val item: ListItem) : ItemMatch
    data class Ambiguous(val candidates: List<ListItem>) : ItemMatch
    data object Missing : ItemMatch
}

/**
 * Exact match wins, ignoring case. Otherwise a unique substring counts, so "milk" crosses off
 * "oat milk" but "milk" against both "milk" and "oat milk" is ambiguous rather than a guess.
 */
internal fun matchListItem(items: List<ListItem>, query: String): ItemMatch {
    val needle = query.trim()
    if (needle.isEmpty()) return ItemMatch.Missing
    items.firstOrNull { it.text.equals(needle, ignoreCase = true) }?.let { return ItemMatch.One(it) }
    val partial = items.filter { it.text.contains(needle, ignoreCase = true) }
    return when (partial.size) {
        0 -> ItemMatch.Missing
        1 -> ItemMatch.One(partial.single())
        else -> ItemMatch.Ambiguous(partial)
    }
}

/**
 * Executes the notes and lists catalog. Validation and dedupe live in [Database] so the store keeps
 * its limits even when a tool call is malformed; this layer only turns rows into spoken results.
 */
class NotesService(private val database: Database) {
    suspend fun call(name: String, args: JsonObject): ToolOutcome = when (name) {
        "note_save" -> saveNote(args)
        "note_search" -> searchNotes(args)
        "note_delete" -> deleteNote(args)
        "list_add" -> addItem(args)
        "list_show" -> showList(args)
        "list_done" -> markDone(args)
        "list_remove" -> removeItem(args)
        "list_clear" -> clearList(args)
        "list_lists" -> lists()
        else -> ToolOutcome(false, "unknown notes tool: $name")
    }

    /** Notes matching [query], newest update first; null or blank returns every note. */
    suspend fun notes(query: String?, limit: Int = NotesTools.MAX_NOTES): List<NoteEntry> =
        database.notes(query, limit)

    /** Inserts or replaces one note by exact title; validation stays in [Database]. */
    suspend fun noteSave(title: String, body: String): NoteEntry = database.saveNote(title, body)

    /** Deletes one note by exact title; false means the title was not stored. */
    suspend fun noteDelete(title: String): Boolean = database.deleteNote(title)

    /** Every list with its undone and total counts, ordered by name. */
    suspend fun listSummaries(): List<ListSummary> = database.listSummaries()

    /** Every item on one list in insertion order. */
    suspend fun listItems(listName: String): List<ListItem> = database.listItems(listName)

    /** Appends one item, or returns the existing row when the same text is already there. */
    suspend fun listAdd(listName: String, text: String): ListAddResult = database.addListItem(listName, text)

    /** Marks one stored item done or undone by id; false means the row disappeared. */
    suspend fun listSetDone(id: Long, done: Boolean): Boolean = database.setListItemDone(id, done)

    /** Removes one stored item by id; false means the row disappeared. */
    suspend fun listDelete(id: Long): Boolean = database.deleteListItem(id)

    private suspend fun saveNote(args: JsonObject): ToolOutcome = try {
        val note = noteSave(text(args, "title"), text(args, "body"))
        ToolOutcome(
            ok = true,
            message = "Saved note \"${note.title}\".",
            data = noteJson(note),
        )
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid note")
    }

    private suspend fun searchNotes(args: JsonObject): ToolOutcome = try {
        val limit = int(args, "limit") ?: NotesTools.DEFAULT_SEARCH_LIMIT
        val query = text(args, "query").trim().takeIf { it.isNotEmpty() }
        val notes = notes(query, limit)
        ToolOutcome(
            ok = true,
            message = when {
                notes.isEmpty() && query == null -> "No notes saved."
                notes.isEmpty() -> "No notes match \"$query\"."
                notes.size == 1 -> "1 note found."
                else -> "${notes.size} notes found."
            },
            data = buildJsonArray {
                for (note in notes) add(noteJson(note))
            },
        )
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid search")
    }

    private suspend fun deleteNote(args: JsonObject): ToolOutcome = try {
        val title = text(args, "title").trim()
        if (noteDelete(title)) {
            ToolOutcome(true, "Deleted note \"$title\".")
        } else {
            ToolOutcome(false, "No note titled \"$title\". Use note_search to see saved notes.")
        }
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid note title")
    }

    private suspend fun addItem(args: JsonObject): ToolOutcome = try {
        val result = listAdd(text(args, "list"), text(args, "item"))
        val list = result.item.listName
        ToolOutcome(
            ok = true,
            message = if (result.added) {
                "Added \"${result.item.text}\" to \"$list\"."
            } else {
                "\"${result.item.text}\" is already on \"$list\"."
            },
            data = buildJsonObject {
                put("list", list)
                put("item", result.item.text)
                put("added", result.added)
                // The whole list lets the phone draw the card after a spoken multi-item add.
                put(
                    "items",
                    buildJsonArray {
                        for (item in listItems(list)) {
                            add(
                                buildJsonObject {
                                    put("text", item.text)
                                    put("done", item.done)
                                },
                            )
                        }
                    },
                )
            },
        )
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid list item")
    }

    private suspend fun showList(args: JsonObject): ToolOutcome = try {
        val name = text(args, "list").trim()
        val items = listItems(name)
        val remaining = items.count { !it.done }
        ToolOutcome(
            ok = true,
            message = if (items.isEmpty()) {
                "The list \"$name\" is empty."
            } else {
                val count = if (items.size == 1) "1 item" else "${items.size} items"
                "\"$name\" has $count, $remaining left."
            },
            data = buildJsonObject {
                put("list", items.firstOrNull()?.listName ?: name)
                put("total", items.size)
                put("remaining", remaining)
                put(
                    "items",
                    buildJsonArray {
                        for (item in items) {
                            add(
                                buildJsonObject {
                                    put("text", item.text)
                                    put("done", item.done)
                                },
                            )
                        }
                    },
                )
            },
        )
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid list name")
    }

    private suspend fun markDone(args: JsonObject): ToolOutcome = withResolved(args) { match ->
        val item = match.item
        listSetDone(item.id, true)
        ToolOutcome(
            ok = true,
            message = if (item.done) {
                "\"${item.text}\" is already crossed off on \"${item.listName}\"."
            } else {
                "Crossed off \"${item.text}\" on \"${item.listName}\"."
            },
            data = itemJson(item.listName, item.text, done = true),
        )
    }

    private suspend fun removeItem(args: JsonObject): ToolOutcome = withResolved(args) { match ->
        val item = match.item
        listDelete(item.id)
        ToolOutcome(
            ok = true,
            message = "Removed \"${item.text}\" from \"${item.listName}\".",
            data = itemJson(item.listName, item.text, done = item.done),
        )
    }

    private suspend fun clearList(args: JsonObject): ToolOutcome = try {
        val name = text(args, "list").trim()
        val onlyDone = bool(args, "only_done")
        val removed = database.clearListItems(name, onlyDone)
        ToolOutcome(
            ok = true,
            message = when {
                removed == 1 -> "Removed 1 item from \"$name\"."
                removed > 1 -> "Removed $removed items from \"$name\"."
                onlyDone -> "No crossed-off items on \"$name\"."
                else -> "The list \"$name\" was already empty."
            },
            data = buildJsonObject {
                put("list", name)
                put("removed", removed)
            },
        )
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid list name")
    }

    private suspend fun lists(): ToolOutcome {
        val summaries = listSummaries()
        return ToolOutcome(
            ok = true,
            message = if (summaries.isEmpty()) {
                "No lists yet."
            } else {
                summaries.joinToString(", ") { "${it.name} (${it.remaining} left)" } + "."
            },
            data = buildJsonArray {
                for (summary in summaries) {
                    add(
                        buildJsonObject {
                            put("list", summary.name)
                            put("remaining", summary.remaining)
                            put("total", summary.total)
                        },
                    )
                }
            },
        )
    }

    /** Resolves the item once for list_done and list_remove so both report the same way. */
    private suspend fun withResolved(
        args: JsonObject,
        block: suspend (ItemMatch.One) -> ToolOutcome,
    ): ToolOutcome = try {
        val name = text(args, "list").trim()
        val query = text(args, "item").trim()
        val items = listItems(name)
        when (val match = matchListItem(items, query)) {
            is ItemMatch.One -> block(match)
            is ItemMatch.Ambiguous -> ToolOutcome(
                ok = false,
                message = "Several items on \"$name\" match \"$query\": " +
                    match.candidates.joinToString(", ") { it.text } + ". Say which one.",
            )
            ItemMatch.Missing -> ToolOutcome(
                ok = false,
                message = if (items.isEmpty()) {
                    "The list \"$name\" is empty."
                } else {
                    "No item matching \"$query\" on \"$name\". Use list_show to see the items."
                },
            )
        }
    } catch (invalid: IllegalArgumentException) {
        ToolOutcome(false, invalid.message ?: "invalid list item")
    }

    private fun noteJson(note: NoteEntry): JsonObject = buildJsonObject {
        put("title", note.title)
        put("body", note.body)
        put("createdAt", note.createdAt)
        put("updatedAt", note.updatedAt)
    }

    private fun itemJson(list: String, text: String, done: Boolean): JsonObject = buildJsonObject {
        put("list", list)
        put("item", text)
        put("done", done)
    }

    private fun text(args: JsonObject, name: String): String =
        (args[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun int(args: JsonObject, name: String): Int? =
        (args[name] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun bool(args: JsonObject, name: String): Boolean =
        (args[name] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false
}
