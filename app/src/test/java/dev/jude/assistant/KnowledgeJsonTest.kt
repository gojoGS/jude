package dev.jude.assistant

import dev.jude.assistant.backend.KnowledgeJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeJsonTest {

    @Test
    fun `memories map key value and updated time`() {
        val memories = KnowledgeJson.memories(
            """
            {
              "memories": [
                {
                  "key": "home city",
                  "value": "Vienna",
                  "updatedAt": "2026-11-20T08:15:00Z",
                  "unexpected": true
                }
              ],
              "serverTime": "ignored"
            }
            """.trimIndent(),
        )

        assertEquals(1, memories.size)
        assertEquals("home city", memories.single().key)
        assertEquals("Vienna", memories.single().value)
        assertEquals("2026-11-20T08:15:00Z", memories.single().updatedAt)
    }

    @Test
    fun `empty memory payloads become empty lists`() {
        assertTrue(KnowledgeJson.memories("{}").isEmpty())
        assertTrue(KnowledgeJson.memories("""{"memories":[]}""").isEmpty())
    }

    @Test
    fun `suggestions map id key value and created time`() {
        val suggestions = KnowledgeJson.suggestions(
            """
            {
              "suggestions": [
                {
                  "id": 7,
                  "key": "sister's birthday",
                  "value": "May 3",
                  "createdAt": "2026-11-24T18:00:00Z",
                  "unexpected": true
                }
              ]
            }
            """.trimIndent(),
        )

        assertEquals(1, suggestions.size)
        assertEquals(7L, suggestions.single().id)
        assertEquals("sister's birthday", suggestions.single().key)
        assertEquals("May 3", suggestions.single().value)
        assertEquals("2026-11-24T18:00:00Z", suggestions.single().createdAt)
    }

    @Test
    fun `empty suggestions payload becomes an empty list`() {
        assertTrue(KnowledgeJson.suggestions("{}").isEmpty())
        assertTrue(KnowledgeJson.suggestions("""{"suggestions":[]}""").isEmpty())
    }

    @Test
    fun `notes map title body and updated time`() {
        val notes = KnowledgeJson.notes(
            """
            {
              "notes": [
                {"title": "wifi", "body": "the code is on the router", "updatedAt": "2026-11-21T09:00:00Z"}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(1, notes.size)
        assertEquals("wifi", notes.single().title)
        assertEquals("the code is on the router", notes.single().body)
        assertEquals("2026-11-21T09:00:00Z", notes.single().updatedAt)
    }

    @Test
    fun `empty notes payload becomes an empty list`() {
        assertTrue(KnowledgeJson.notes("{}").isEmpty())
    }

    @Test
    fun `lists keep grouping, item ids, and done flags`() {
        val lists = KnowledgeJson.lists(
            """
            {
              "lists": [
                {
                  "name": "shopping list",
                  "items": [
                    {"id": 1, "text": "milk", "done": false},
                    {"id": 2, "text": "bread", "done": true, "extra": "ignored"}
                  ]
                },
                {"name": "work", "items": [{"id": 3, "text": "timesheet"}]}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(listOf("shopping list", "work"), lists.map { it.name })
        assertEquals(listOf(1L, 2L), lists.first().items.map { it.id })
        assertEquals(listOf("milk", "bread"), lists.first().items.map { it.text })
        assertEquals(listOf(false, true), lists.first().items.map { it.done })
        assertEquals(listOf("timesheet"), lists.last().items.map { it.text })
        assertEquals(false, lists.last().items.single().done)
    }

    @Test
    fun `empty lists payload becomes an empty list`() {
        assertTrue(KnowledgeJson.lists("{}").isEmpty())
    }

    @Test
    fun `snapshot combines all payloads and counts remaining items`() {
        val snapshot = KnowledgeJson.snapshot(
            memoriesRaw = """{"memories":[{"key":"k","value":"v","updatedAt":"now"}]}""",
            notesRaw = """{"notes":[{"title":"t","body":"b","updatedAt":"now"}]}""",
            listsRaw = """
                {"lists":[
                  {"name":"a","items":[{"id":1,"text":"x","done":true},{"id":2,"text":"y","done":false}]}
                ]}
            """.trimIndent(),
            suggestionsRaw = """{"suggestions":[{"id":3,"key":"k","value":"v"}]}""",
        )

        assertEquals(1, snapshot.memories.size)
        assertEquals(1, snapshot.notes.size)
        assertEquals(1, snapshot.suggestions.size)
        assertEquals(2, snapshot.listItemCount)
        assertEquals(1, snapshot.listRemaining)
    }
}
