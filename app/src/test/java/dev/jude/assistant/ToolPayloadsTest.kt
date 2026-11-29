package dev.jude.assistant

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the app-side codec to the literal wire keys. The contracts module has the matching
 * round-trip test, so a key rename on either side fails one suite instead of a phone at runtime.
 */
class ToolPayloadsTest {

    private fun json(text: String): JSONObject = JSONObject(text)

    /** `JSONObject.similar` is missing from the Android compile stub, so compare recursively. */
    private fun assertJsonSimilar(expected: JSONObject, actual: JSONObject) {
        val expectedKeys = expected.keys().asSequence().toSet()
        val actualKeys = actual.keys().asSequence().toSet()
        assertEquals(expectedKeys, actualKeys)
        for (key in expectedKeys) assertJsonValue(expected.opt(key), actual.opt(key))
    }

    private fun assertJsonValue(expected: Any?, actual: Any?) {
        when (expected) {
            is JSONObject -> assertJsonSimilar(expected, actual as JSONObject)
            is JSONArray -> {
                val actualArray = actual as JSONArray
                assertEquals(expected.length(), actualArray.length())
                for (index in 0 until expected.length()) {
                    assertJsonValue(expected.opt(index), actualArray.opt(index))
                }
            }
            null, JSONObject.NULL -> assertTrue(actual == null || actual == JSONObject.NULL)
            is Number -> assertEquals(expected.toDouble(), (actual as Number).toDouble(), 0.0)
            else -> assertEquals(expected, actual)
        }
    }

    @Test
    fun `args decodes every family`() {
        assertEquals(
            TimerArgsData(seconds = 90, label = "pasta"),
            ToolPayloads.args("set_timer", json("""{"seconds":90,"label":"pasta"}""")),
        )
        assertEquals(
            AlarmArgsData(hour = 7, minute = 30, label = "Work", days = listOf(2, 3)),
            ToolPayloads.args("set_alarm", json("""{"hour":7,"minute":30,"label":"Work","days":[2,3]}""")),
        )
        assertEquals(
            ReminderAddArgsData(
                text = "Call the landlord",
                note = "Ask about the boiler",
                kind = "task",
                dueAt = "2026-11-26T17:00:00+01:00",
                days = listOf(5),
            ),
            ToolPayloads.args(
                "reminder_add",
                json(
                    """{"text":"Call the landlord","note":"Ask about the boiler","kind":"task","dueAt":"2026-11-26T17:00:00+01:00","days":[5]}""",
                ),
            ),
        )
        assertEquals(
            ReminderListArgsData(filter = "today", limit = 5),
            ToolPayloads.args("reminder_list", json("""{"filter":"today","limit":5}""")),
        )
        assertEquals(
            ReminderUpdateArgsData(id = 9L, text = "New text", done = true),
            ToolPayloads.args(
                "reminder_update",
                json("""{"id":9,"text":"New text","done":true}"""),
            ),
        )
        assertEquals(
            ReminderDoneArgsData(id = 9L, done = false),
            ToolPayloads.args("reminder_done", json("""{"id":9,"done":false}""")),
        )
        assertEquals(
            TorchArgsData(on = true),
            ToolPayloads.args("control_torch", json("""{"on":true}""")),
        )
        assertEquals(
            VolumeArgsData(stream = "media", percent = 40),
            ToolPayloads.args("set_volume", json("""{"stream":"media","percent":40}""")),
        )
        assertEquals(
            OpenAppArgsData(name = "Spotify"),
            ToolPayloads.args("open_app", json("""{"name":"Spotify"}""")),
        )
        assertEquals(
            OpenUrlArgsData(url = "https://example.org"),
            ToolPayloads.args("open_url", json("""{"url":"https://example.org"}""")),
        )
        assertEquals(NoToolArgs, ToolPayloads.args("device_status", json("{}")))
        assertEquals(NoToolArgs, ToolPayloads.args("list_reminders", json("{}")))
        assertEquals(NoToolArgs, ToolPayloads.args("media_status", json("{}")))
        assertEquals(NoToolArgs, ToolPayloads.args("spotify_status", json("{}")))
        assertEquals(NoToolArgs, ToolPayloads.args("spotify_pause", json("{}")))
        assertEquals(NoToolArgs, ToolPayloads.args("spotify_next", json("{}")))
        assertEquals(NoToolArgs, ToolPayloads.args("spotify_previous", json("{}")))
        assertEquals(
            CancelReminderArgsData(id = 7L),
            ToolPayloads.args("cancel_reminder", json("""{"id":7}""")),
        )
        assertEquals(
            ListNotificationsArgsData(limit = 5),
            ToolPayloads.args("list_notifications", json("""{"limit":5}""")),
        )
        assertEquals(
            ReadSmsArgsData(contact = "Anna", query = "train", limit = 3),
            ToolPayloads.args("read_sms", json("""{"contact":"Anna","query":"train","limit":3}""")),
        )
        assertEquals(
            DismissNotificationArgsData(key = "k"),
            ToolPayloads.args("dismiss_notification", json("""{"key":"k"}""")),
        )
        assertEquals(
            ReplyNotificationArgsData(key = "k", text = "running late"),
            ToolPayloads.args("reply_notification", json("""{"key":"k","text":"running late"}""")),
        )
        assertEquals(
            MediaControlArgsData(action = "next"),
            ToolPayloads.args("media_control", json("""{"action":"next"}""")),
        )
        assertEquals(
            SetDndArgsData(mode = "priority"),
            ToolPayloads.args("set_dnd", json("""{"mode":"priority"}""")),
        )
        assertEquals(
            SearchContactsArgsData(query = "Anna", limit = 4),
            ToolPayloads.args("search_contacts", json("""{"query":"Anna","limit":4}""")),
        )
        assertEquals(
            CallContactArgsData(name = "Anna", number = "+36301234567"),
            ToolPayloads.args("call_contact", json("""{"name":"Anna","number":"+36301234567"}""")),
        )
        assertEquals(
            ComposeSmsArgsData(name = "Anna", number = "", body = "On my way"),
            ToolPayloads.args("compose_sms", json("""{"name":"Anna","body":"On my way"}""")),
        )
        assertEquals(
            ComposeEmailArgsData(to = "a@example.org", subject = "Hi", body = "Hello"),
            ToolPayloads.args("compose_email", json("""{"to":"a@example.org","subject":"Hi","body":"Hello"}""")),
        )
        assertEquals(
            OpenMapsArgsData(query = "coffee", navigate = true, mode = "walking"),
            ToolPayloads.args("open_maps", json("""{"query":"coffee","navigate":true,"mode":"walking"}""")),
        )
        assertEquals(
            SpotifySearchArgsData(query = "jazz", type = "album", limit = 7),
            ToolPayloads.args("spotify_search", json("""{"query":"jazz","type":"album","limit":7}""")),
        )
        assertEquals(
            SpotifyPlayArgsData(query = "jazz", uri = ""),
            ToolPayloads.args("spotify_play", json("""{"query":"jazz"}""")),
        )
        assertEquals(
            SpotifyOpenArgsData(query = "jazz"),
            ToolPayloads.args("spotify_open", json("""{"query":"jazz"}""")),
        )
        assertEquals(
            ConfirmationArgsData(
                title = "Send",
                message = "Now?",
                kind = "Email",
                fields = listOf(ToolField("To", "a@example.org")),
                note = "Cannot undo.",
                allowLabel = "Send",
            ),
            ToolPayloads.args(
                "request_confirmation",
                json(
                    """{"title":"Send","message":"Now?","kind":"Email","fields":[{"label":"To","value":"a@example.org"}],"note":"Cannot undo.","allowLabel":"Send"}""",
                ),
            ),
        )
        assertEquals(
            CalendarCreateArgsData(
                title = "Vet appointment",
                start = "2026-02-01",
                end = "2026-02-02",
                location = "Clinic",
                allDay = true,
                calendarName = "Personal",
                attendees = "Anna",
            ),
            ToolPayloads.args(
                "create_event",
                json(
                    """{"title":"Vet appointment","start":"2026-02-01","end":"2026-02-02","all_day":true,"location":"Clinic","calendarName":"Personal","attendees":"Anna"}""",
                ),
            ),
        )
        assertEquals(
            CalendarUpdateArgsData(
                id = 7L,
                start = "2026-02-01T16:00:00+01:00",
                durationMinutes = 45,
            ),
            ToolPayloads.args(
                "update_event",
                json("""{"id":7,"start":"2026-02-01T16:00:00+01:00","durationMinutes":45}"""),
            ),
        )
        assertEquals(
            CalendarDeleteArgsData(id = 7L, title = "Vet appointment", scope = "single"),
            ToolPayloads.args(
                "delete_event",
                json("""{"id":7,"title":"Vet appointment","scope":"single"}"""),
            ),
        )
        assertEquals(
            CalendarUndoArgsData(id = 7L),
            ToolPayloads.args("undo_event_delete", json("""{"id":7}""")),
        )
    }

    @Test
    fun `args falls back to defaults when fields are missing`() {
        assertEquals(TimerArgsData(), ToolPayloads.args("set_timer", json("{}")))
        assertEquals(AlarmArgsData(), ToolPayloads.args("set_alarm", json("{}")))
        assertEquals(ReminderAddArgsData(), ToolPayloads.args("reminder_add", json("{}")))
        assertEquals(ReminderListArgsData(), ToolPayloads.args("reminder_list", json("{}")))
        assertEquals(ReminderUpdateArgsData(), ToolPayloads.args("reminder_update", json("{}")))
        assertEquals(ReminderDoneArgsData(), ToolPayloads.args("reminder_done", json("{}")))
        assertEquals(TorchArgsData(on = false), ToolPayloads.args("control_torch", json("{}")))
        assertEquals(VolumeArgsData(), ToolPayloads.args("set_volume", json("{}")))
        assertEquals(OpenAppArgsData(), ToolPayloads.args("open_app", json("{}")))
        assertEquals(OpenUrlArgsData(), ToolPayloads.args("open_url", json("{}")))
        assertEquals(CancelReminderArgsData(), ToolPayloads.args("cancel_reminder", json("{}")))
        assertEquals(ListNotificationsArgsData(), ToolPayloads.args("list_notifications", json("{}")))
        assertEquals(ReadSmsArgsData(), ToolPayloads.args("read_sms", json("{}")))
        assertEquals(DismissNotificationArgsData(), ToolPayloads.args("dismiss_notification", json("{}")))
        assertEquals(ReplyNotificationArgsData(), ToolPayloads.args("reply_notification", json("{}")))
        assertEquals(MediaControlArgsData(), ToolPayloads.args("media_control", json("{}")))
        assertEquals(SetDndArgsData(), ToolPayloads.args("set_dnd", json("{}")))
        assertEquals(SearchContactsArgsData(), ToolPayloads.args("search_contacts", json("{}")))
        assertEquals(CallContactArgsData(), ToolPayloads.args("call_contact", json("{}")))
        assertEquals(ComposeSmsArgsData(), ToolPayloads.args("compose_sms", json("{}")))
        assertEquals(ComposeEmailArgsData(), ToolPayloads.args("compose_email", json("{}")))
        assertEquals(OpenMapsArgsData(), ToolPayloads.args("open_maps", json("{}")))
        assertEquals(SpotifySearchArgsData(), ToolPayloads.args("spotify_search", json("{}")))
        assertEquals(SpotifyPlayArgsData(), ToolPayloads.args("spotify_play", json("{}")))
        assertEquals(SpotifyOpenArgsData(), ToolPayloads.args("spotify_open", json("{}")))
        assertEquals(ConfirmationArgsData(), ToolPayloads.args("request_confirmation", json("{}")))
        assertEquals(CalendarCreateArgsData(), ToolPayloads.args("create_event", json("{}")))
        assertEquals(CalendarUpdateArgsData(), ToolPayloads.args("update_event", json("{}")))
        assertEquals(CalendarDeleteArgsData(), ToolPayloads.args("delete_event", json("{}")))
        assertEquals(CalendarUndoArgsData(), ToolPayloads.args("undo_event_delete", json("{}")))
    }

    @Test
    fun `args survives wrong types without throwing`() {
        assertEquals(
            TimerArgsData(seconds = 0, label = ""),
            ToolPayloads.args("set_timer", json("""{"seconds":"abc","label":{}}""")),
        )
        assertEquals(
            AlarmArgsData(hour = -1, minute = -1, days = emptyList()),
            ToolPayloads.args("set_alarm", json("""{"hour":{},"minute":[],"days":"nope"}""")),
        )
        assertEquals(TorchArgsData(on = true), ToolPayloads.args("control_torch", json("""{"on":"true"}""") ))
        assertEquals(TorchArgsData(on = false), ToolPayloads.args("control_torch", json("""{"on":{}}""") ))
        assertEquals(
            ListNotificationsArgsData(limit = 0),
            ToolPayloads.args("list_notifications", json("""{"limit":{}}""")),
        )
        assertEquals(
            OpenMapsArgsData(query = "7", navigate = true, mode = ""),
            ToolPayloads.args("open_maps", json("""{"query":7,"navigate":"yes","mode":null}""")),
        )
        assertEquals(
            ConfirmationArgsData(fields = listOf(ToolField("1", "true"))),
            ToolPayloads.args(
                "request_confirmation",
                json("""{"fields":[{"label":1,"value":true}]}"""),
            ),
        )
    }

    @Test
    fun `unknown tool stays unknown`() {
        assertNull(ToolPayloads.args("future_tool", json("{}")))
        assertNull(ToolPayloads.result("future_tool", json("{}")))
    }

    @Test
    fun `args encode round-trips through the codec`() {
        val samples = listOf(
            "set_timer" to TimerArgsData(90, "pasta"),
            "set_alarm" to AlarmArgsData(7, 30, "Work", listOf(2, 3)),
            "reminder_add" to ReminderAddArgsData(
                "Call the landlord",
                "Ask about the boiler",
                "task",
                "2026-11-26T17:00:00+01:00",
                null,
                listOf(5),
            ),
            "reminder_list" to ReminderListArgsData("today", 5),
            "reminder_update" to ReminderUpdateArgsData(9L, "New text", "New note", null, 30, listOf(2), true),
            "reminder_done" to ReminderDoneArgsData(9L, true),
            "control_torch" to TorchArgsData(true),
            "set_volume" to VolumeArgsData("media", 40),
            "open_app" to OpenAppArgsData("Spotify"),
            "open_url" to OpenUrlArgsData("https://example.org"),
            "device_status" to NoToolArgs,
            "cancel_reminder" to CancelReminderArgsData(7L),
            "list_notifications" to ListNotificationsArgsData(5),
            "read_sms" to ReadSmsArgsData("Anna", "train", 3),
            "dismiss_notification" to DismissNotificationArgsData("k"),
            "reply_notification" to ReplyNotificationArgsData("k", "running late"),
            "media_control" to MediaControlArgsData("next"),
            "set_dnd" to SetDndArgsData("priority"),
            "search_contacts" to SearchContactsArgsData("Anna", 4),
            "call_contact" to CallContactArgsData("Anna", "+36301234567"),
            "compose_sms" to ComposeSmsArgsData("Anna", "", "On my way"),
            "compose_email" to ComposeEmailArgsData("a@example.org", "Hi", "Hello"),
            "open_maps" to OpenMapsArgsData("coffee", true, "walking"),
            "spotify_search" to SpotifySearchArgsData("jazz", "album", 7),
            "spotify_play" to SpotifyPlayArgsData("jazz", ""),
            "spotify_open" to SpotifyOpenArgsData("jazz"),
            "request_confirmation" to ConfirmationArgsData(
                "Send",
                "Now?",
                "Email",
                listOf(ToolField("To", "a@example.org")),
                "Cannot undo.",
                "Send",
            ),
            "create_event" to CalendarCreateArgsData(
                "Vet appointment",
                "2026-02-01T09:00:00+01:00",
                "2026-02-01T09:30:00+01:00",
                30,
                "Clinic",
                "Bring the forms",
                false,
                3L,
                "Personal",
                "Anna",
            ),
            "update_event" to CalendarUpdateArgsData(
                7L,
                "Vet appointment",
                "2026-02-01T16:00:00+01:00",
                null,
                45,
                "New clinic",
                null,
            ),
            "delete_event" to CalendarDeleteArgsData(7L, "Vet appointment", "all"),
            "undo_event_delete" to CalendarUndoArgsData(7L),
        )
        for ((tool, sample) in samples) {
            assertEquals(tool, sample, ToolPayloads.args(tool, ToolPayloads.encodeArgs(sample)))
        }
    }

    @Test
    fun `result decodes every family`() {
        assertEquals(
            TimerResultData(id = 4L, triggerAt = 1_700_000_000_000L, exact = true, notifications = true),
            ToolPayloads.result(
                "set_timer",
                json("""{"id":4,"kind":"timer","triggerAt":1700000000000,"exact":true,"notifications":true}"""),
            ),
        )
        assertEquals(
            AlarmResultData(
                id = 8L,
                triggerAt = 1_700_000_000_000L,
                hour = 7,
                minute = 30,
                days = listOf(2, 3),
                notifications = true,
            ),
            ToolPayloads.result(
                "set_alarm",
                json(
                    """{"id":8,"kind":"alarm","triggerAt":1700000000000,"hour":7,"minute":30,"days":[2,3],"exact":false,"notifications":true}""",
                ),
            ),
        )
        assertEquals(
            RemindersResultData(
                listOf(ReminderItemData(4L, "timer", 1_700_000_000_000L, "12:30", "pasta", emptyList())),
            ),
            ToolPayloads.result(
                "list_reminders",
                json("""{"reminders":[{"id":4,"kind":"timer","triggerAt":1700000000000,"at":"12:30","label":"pasta","days":[]}]}"""),
            ),
        )
        assertEquals(
            ReminderChangeResultData(
                id = 9L,
                text = "Call the landlord",
                note = "Ask about the boiler",
                dueAt = 1_700_000_000_000L,
                at = "today 17:00",
                kind = "task",
                done = false,
            ),
            ToolPayloads.result(
                "reminder_add",
                json(
                    """{"id":9,"text":"Call the landlord","note":"Ask about the boiler","dueAt":1700000000000,"at":"today 17:00","kind":"task","done":false}""",
                ),
            ),
        )
        assertEquals(
            ReminderListResultData(
                listOf(
                    ReminderTaskData(
                        id = 9L,
                        text = "Call the landlord",
                        note = "",
                        dueAt = 1_700_000_000_000L,
                        at = "today 17:00",
                        kind = "task",
                        done = true,
                    ),
                ),
            ),
            ToolPayloads.result(
                "reminder_list",
                json(
                    """{"reminders":[{"id":9,"text":"Call the landlord","note":"","dueAt":1700000000000,"at":"today 17:00","kind":"task","done":true}]}""",
                ),
            ),
        )
        assertEquals(TorchResultData(true), ToolPayloads.result("control_torch", json("""{"on":true}""")))
        assertEquals(
            VolumeResultData("media", 40, 40, true),
            ToolPayloads.result(
                "set_volume",
                json("""{"stream":"media","requestedPercent":40,"actualPercent":40,"verified":true}"""),
            ),
        )
        assertEquals(
            AppOpenedResultData("com.spotify.music", "Spotify"),
            ToolPayloads.result(
                "open_app",
                json("""{"package":"com.spotify.music","label":"Spotify"}"""),
            ),
        )
        assertEquals(
            AppBlockedResultData("com.example", true),
            ToolPayloads.result("open_app", json("""{"package":"com.example","blocked":true}""")),
        )
        assertEquals(
            AppChoicesResultData(listOf("One", "Two")),
            ToolPayloads.result("open_app", json("""{"candidates":["One","Two"]}""")),
        )
        assertEquals(
            LinkResultData("https://example.org"),
            ToolPayloads.result("open_url", json("""{"url":"https://example.org"}""")),
        )
        assertEquals(
            NotificationsResultData(
                listOf(
                    NotificationItemData("k", "com.example", "Example", "Hello", "World", 1L, false, true),
                ),
                total = 1,
            ),
            ToolPayloads.result(
                "list_notifications",
                json(
                    """{"notifications":[{"key":"k","package":"com.example","app":"Example","title":"Hello","text":"World","postedAt":1,"ongoing":false,"clearable":true}],"total":1}""",
                ),
            ),
        )
        assertEquals(
            DismissedResultData("k", "com.example", "Example"),
            ToolPayloads.result(
                "dismiss_notification",
                json("""{"key":"k","package":"com.example","app":"Example"}"""),
            ),
        )
        assertEquals(
            ReplyNotificationResultData("k", "com.example", "Example"),
            ToolPayloads.result(
                "reply_notification",
                json("""{"key":"k","package":"com.example","app":"Example"}"""),
            ),
        )
        assertEquals(
            MediaStatusResultData(playing = false, controls = MediaControlsData()),
            ToolPayloads.result("media_status", json("""{"playing":false,"controls":{}}""")),
        )
        assertEquals(
            MediaControlResultData("pause", "com.spotify.music", "Spotify", false),
            ToolPayloads.result(
                "media_control",
                json("""{"action":"pause","package":"com.spotify.music","app":"Spotify","playing":false}"""),
            ),
        )
        assertEquals(
            DndResultData("priority", "priority", true),
            ToolPayloads.result(
                "set_dnd",
                json("""{"requested":"priority","actual":"priority","verified":true}"""),
            ),
        )
        assertEquals(
            ContactsResultData(listOf(ContactItemData("Anna", listOf("+36301234567"), listOf("a@example.org")))),
            ToolPayloads.result(
                "search_contacts",
                json("""{"contacts":[{"name":"Anna","phones":["+36301234567"],"emails":["a@example.org"]}]}"""),
            ),
        )
        assertEquals(
            CallResultData("Anna", "+36301234567"),
            ToolPayloads.result(
                "call_contact",
                json("""{"name":"Anna","number":"+36301234567"}"""),
            ),
        )
        assertEquals(
            RecipientsResultData(listOf(RecipientCandidateData("Anna", "1"), RecipientCandidateData("Anna", "2"))),
            ToolPayloads.result(
                "call_contact",
                json("""{"candidates":[{"name":"Anna","number":"1"},{"name":"Anna","number":"2"}]}"""),
            ),
        )
        assertEquals(
            ComposedSmsResultData("+36301234567", true),
            ToolPayloads.result(
                "compose_sms",
                json("""{"number":"+36301234567","hasBody":true}"""),
            ),
        )
        assertEquals(
            ComposedEmailResultData("a@example.org", true, true),
            ToolPayloads.result(
                "compose_email",
                json("""{"to":"a@example.org","hasSubject":true,"hasBody":true}"""),
            ),
        )
        assertEquals(
            MapsResultData("coffee", null, null),
            ToolPayloads.result("open_maps", json("""{"query":"coffee"}""")),
        )
        assertEquals(
            MapsResultData("coffee", true, "walking"),
            ToolPayloads.result(
                "open_maps",
                json("""{"query":"coffee","navigate":true,"mode":"walking"}"""),
            ),
        )
        assertEquals(
            SpotifyStatusResultData(
                configured = true,
                authenticated = true,
                activeDevice = SpotifyDeviceData("device", "Pixel", "phone", 60),
                track = "Song",
                artist = "Artist",
                album = "Album",
                uri = "spotify:track:1",
                playing = true,
            ),
            ToolPayloads.result(
                "spotify_status",
                json(
                    """{"configured":true,"authenticated":true,"activeDevice":{"id":"device","name":"Pixel","type":"phone","volumePercent":60},"track":"Song","artist":"Artist","album":"Album","uri":"spotify:track:1","playing":true}""",
                ),
            ),
        )
        assertEquals(
            SpotifySearchResultData(
                configured = true,
                authenticated = true,
                query = "jazz",
                type = "album",
                count = 1,
                results = listOf(SpotifyHitData("album", "Kind of Blue", "Miles Davis", "", "spotify:album:1", "1")),
            ),
            ToolPayloads.result(
                "spotify_search",
                json(
                    """{"configured":true,"authenticated":true,"query":"jazz","type":"album","count":1,"results":[{"type":"album","name":"Kind of Blue","artist":"Miles Davis","album":"","uri":"spotify:album:1","id":"1"}]}""",
                ),
            ),
        )
        assertEquals(
            SpotifySearchResultData(
                configured = false,
                authenticated = false,
                query = "jazz",
                opened = true,
            ),
            ToolPayloads.result(
                "spotify_search",
                json("""{"opened":true,"query":"jazz","configured":false,"authenticated":false}"""),
            ),
        )
        assertEquals(
            SpotifyOpenResultData(true, "com.spotify.music", null, null, null),
            ToolPayloads.result(
                "spotify_open",
                json("""{"opened":true,"package":"com.spotify.music"}"""),
            ),
        )
        assertEquals(
            SpotifyPlaybackResultData(
                playing = true,
                track = "Song",
                artist = "Artist",
                album = "Album",
                uri = "spotify:track:1",
                activeDevice = SpotifyDeviceData("device", "Pixel", "phone", 60),
                requestedUri = "spotify:track:1",
                requestedType = "track",
                verified = true,
            ),
            ToolPayloads.result(
                "spotify_play",
                json(
                    """{"playing":true,"track":"Song","artist":"Artist","album":"Album","uri":"spotify:track:1","activeDevice":{"id":"device","name":"Pixel","type":"phone","volumePercent":60},"requestedUri":"spotify:track:1","requestedType":"track","verified":true}""",
                ),
            ),
        )
        assertEquals(
            SpotifyPlaybackResultData(
                playing = false,
                track = "Song",
                artist = "Artist",
                album = "Album",
                uri = "spotify:track:1",
                action = "pause",
                verified = true,
            ),
            ToolPayloads.result(
                "spotify_pause",
                json(
                    """{"playing":false,"track":"Song","artist":"Artist","album":"Album","uri":"spotify:track:1","activeDevice":null,"action":"pause","verified":true}""",
                ),
            ),
        )
        assertEquals(
            SmsResultData(
                messages = listOf(SmsMessageData("Anna", "Hi", 1L, "1970-01-01 00:00")),
                conversations = listOf(SmsConversationData("Anna", 1L, "1970-01-01 00:00", 1)),
                matched = 1,
                total = 2,
                source = "inbox",
                shown = 1,
            ),
            ToolPayloads.result(
                "read_sms",
                json(
                    """{"messages":[{"from":"Anna","text":"Hi","at":1,"time":"1970-01-01 00:00"}],"conversations":[{"from":"Anna","lastAt":1,"time":"1970-01-01 00:00","count":1}],"matched":1,"total":2,"source":"inbox","shown":1}""",
                ),
            ),
        )
        assertEquals(
            ConfirmationResultData(
                allowed = true,
                title = "Send",
                message = "",
                kind = "",
                fields = emptyList(),
                note = "",
                allowLabel = "Send",
            ),
            ToolPayloads.result(
                "request_confirmation",
                json("""{"allowed":true,"title":"Send","message":"","kind":"","fields":[],"note":"","allowLabel":"Send"}"""),
            ),
        )
        assertEquals(
            CalendarResultData(
                events = listOf(
                    CalendarEventItemData(
                        title = "Standup",
                        start = "2026-02-01T09:00:00+01:00",
                        end = "2026-02-01T10:00:00+01:00",
                        startAt = 1_700_000_000_000L,
                        endAt = 1_700_003_600_000L,
                        allDay = false,
                        location = "Office",
                        calendar = "Personal",
                        organizer = "me@example.org",
                        selfStatus = "accepted",
                        id = 42L,
                    ),
                ),
                count = 1,
                matched = 1,
                calendars = 1,
                timezone = "Europe/Budapest",
                windowStart = "2026-02-01T00:00:00+01:00",
                windowEnd = "2026-02-02T00:00:00+01:00",
                windowStartAt = 1_769_990_400_000L,
                windowEndAt = 1_770_076_800_000L,
            ),
            ToolPayloads.result(
                "calendar_events",
                ToolPayloads.encodeResult(
                    CalendarResultData(
                        events = listOf(
                            CalendarEventItemData(
                                title = "Standup",
                                start = "2026-02-01T09:00:00+01:00",
                                end = "2026-02-01T10:00:00+01:00",
                                startAt = 1_700_000_000_000L,
                                endAt = 1_700_003_600_000L,
                                allDay = false,
                                location = "Office",
                                calendar = "Personal",
                                organizer = "me@example.org",
                                selfStatus = "accepted",
                                id = 42L,
                            ),
                        ),
                        count = 1,
                        matched = 1,
                        calendars = 1,
                        timezone = "Europe/Budapest",
                        windowStart = "2026-02-01T00:00:00+01:00",
                        windowEnd = "2026-02-02T00:00:00+01:00",
                        windowStartAt = 1_769_990_400_000L,
                        windowEndAt = 1_770_076_800_000L,
                    ),
                ),
            ),
        )
        assertEquals(
            CalendarWriteResultData(
                id = 12L,
                title = "Vet appointment",
                action = "created",
                start = "2026-02-01T09:00:00+01:00",
                end = "2026-02-01T09:30:00+01:00",
                startAt = 1_700_000_000_000L,
                endAt = 1_700_001_800_000L,
                calendar = "Personal",
                calendarId = 3L,
                note = "No invitation was sent.",
            ),
            ToolPayloads.result(
                "create_event",
                json(
                    """{"id":12,"title":"Vet appointment","action":"created","start":"2026-02-01T09:00:00+01:00","end":"2026-02-01T09:30:00+01:00","startAt":1700000000000,"endAt":1700001800000,"allDay":false,"calendar":"Personal","calendarId":3,"invitesSent":false,"note":"No invitation was sent."}""",
                ),
            ),
        )
        assertEquals(
            CalendarWriteResultData(
                id = 7L,
                title = "Vet appointment",
                action = "deleted",
                start = "2026-02-01",
                end = "2026-02-02",
                startAt = 1_700_000_000_000L,
                endAt = 1_700_086_400_000L,
                allDay = true,
                calendar = "Personal",
                calendarId = 3L,
                undoUntil = 1_700_086_400_000L,
            ),
            ToolPayloads.result(
                "delete_event",
                json(
                    """{"id":7,"title":"Vet appointment","action":"deleted","start":"2026-02-01","end":"2026-02-02","startAt":1700000000000,"endAt":1700086400000,"allDay":true,"calendar":"Personal","calendarId":3,"undoUntil":1700086400000,"invitesSent":false,"note":""}""",
                ),
            ),
        )
        assertEquals(
            ConfirmationResultData(allowed = false),
            ToolPayloads.result("request_confirmation", json("""{"allowed":false}""")),
        )
        assertEquals(
            DeviceStatusResultData(
                time = "2026-11-24 10:00:00",
                timezone = "Europe/Budapest",
                batteryPercent = 80,
                charging = true,
                network = NetworkData("wifi", true),
                volumes = VolumeLevelsData(40, 50, 60, 70),
                ringerMode = "normal",
                dndAccess = true,
                dnd = "off",
                notificationAccess = true,
                contactsAccess = false,
                callAccess = true,
                screenOn = true,
                device = "Google Pixel",
                androidVersion = "16",
                sdkInt = 36,
                appVersion = "0.1.0",
                appVersionCode = 1,
                locale = "en-US",
                actionsEnabled = true,
                backgroundBridge = false,
                reminders = 2,
            ),
            ToolPayloads.result(
                "device_status",
                json(
                    """{"time":"2026-11-24 10:00:00","timezone":"Europe/Budapest","batteryPercent":80,"charging":true,"network":{"transport":"wifi","validated":true},"volumes":{"media":40,"ring":50,"alarm":60,"notification":70},"ringerMode":"normal","dndAccess":true,"dnd":"off","notificationAccess":true,"contactsAccess":false,"callAccess":true,"screenOn":true,"device":"Google Pixel","androidVersion":"16","sdkInt":36,"appVersion":"0.1.0","appVersionCode":1,"locale":"en-US","actionsEnabled":true,"backgroundBridge":false,"reminders":2}""",
                ),
            ),
        )
        assertNull(ToolPayloads.result("cancel_reminder", null))
    }

    @Test
    fun `result encoding keeps the wire keys`() {
        val cases = listOf(
            TimerResultData(4L, triggerAt = 1_700_000_000_000L, exact = true, notifications = true) to
                """{"id":4,"kind":"timer","triggerAt":1700000000000,"exact":true,"notifications":true}""",
            AlarmResultData(8L, triggerAt = 1_700_000_000_000L, hour = 7, minute = 30, days = listOf(2, 3)) to
                """{"id":8,"kind":"alarm","triggerAt":1700000000000,"hour":7,"minute":30,"days":[2,3],"exact":false,"notifications":false}""",
            ReminderChangeResultData(
                id = 9L,
                text = "Call the landlord",
                note = "",
                dueAt = 1_700_000_000_000L,
                at = "today 17:00",
                kind = "task",
                done = false,
            ) to
                """{"id":9,"text":"Call the landlord","note":"","dueAt":1700000000000,"at":"today 17:00","kind":"task","done":false}""",
            TorchResultData(true) to """{"on":true}""",
            VolumeResultData("media", 40, 40, true) to
                """{"stream":"media","requestedPercent":40,"actualPercent":40,"verified":true}""",
            AppOpenedResultData("com.spotify.music", "Spotify") to
                """{"package":"com.spotify.music","label":"Spotify"}""",
            AppBlockedResultData("com.example") to """{"package":"com.example","blocked":true}""",
            AppChoicesResultData(listOf("One", "Two")) to """{"candidates":["One","Two"]}""",
            LinkResultData("https://example.org") to """{"url":"https://example.org"}""",
            DismissedResultData("k", "com.example", "Example") to
                """{"key":"k","package":"com.example","app":"Example"}""",
            MediaStatusResultData(playing = false, controls = null) to
                """{"playing":false,"controls":{}}""",
            MediaControlResultData("pause", "com.spotify.music", "Spotify", false) to
                """{"action":"pause","package":"com.spotify.music","app":"Spotify","playing":false}""",
            DndResultData("priority", "priority", true) to
                """{"requested":"priority","actual":"priority","verified":true}""",
            CallResultData("Anna", "+36301234567") to
                """{"name":"Anna","number":"+36301234567"}""",
            RecipientsResultData(listOf(RecipientCandidateData("Anna", "1"))) to
                """{"candidates":[{"name":"Anna","number":"1"}]}""",
            ComposedSmsResultData("+36301234567", true) to
                """{"number":"+36301234567","hasBody":true}""",
            ComposedEmailResultData("a@example.org", true, true) to
                """{"to":"a@example.org","hasSubject":true,"hasBody":true}""",
            MapsResultData("coffee") to """{"query":"coffee"}""",
            MapsResultData("coffee", true, "walking") to
                """{"query":"coffee","navigate":true,"mode":"walking"}""",
            SpotifyOpenResultData(true, "com.spotify.music") to
                """{"opened":true,"package":"com.spotify.music"}""",
            SpotifyPlaybackResultData(action = "next", verified = true) to
                """{"playing":false,"track":"","artist":"","album":"","uri":"","activeDevice":null,"action":"next","verified":true}""",
            ConfirmationResultData(allowed = false) to """{"allowed":false}""",
            ConfirmationResultData(
                allowed = true,
                title = "Send",
                message = "",
                kind = "",
                fields = listOf(ToolField("To", "a@example.org")),
                note = "",
                allowLabel = "Send",
            ) to
                """{"allowed":true,"title":"Send","message":"","kind":"","fields":[{"label":"To","value":"a@example.org"}],"note":"","allowLabel":"Send"}""",
            CalendarWriteResultData(
                id = 7L,
                title = "Vet appointment",
                action = "deleted",
                start = "2026-02-01",
                end = "2026-02-02",
                startAt = 1_700_000_000_000L,
                endAt = 1_700_086_400_000L,
                allDay = true,
                calendar = "Personal",
                calendarId = 3L,
                undoUntil = 1_700_086_400_000L,
            ) to
                """{"id":7,"title":"Vet appointment","action":"deleted","start":"2026-02-01","end":"2026-02-02","startAt":1700000000000,"endAt":1700086400000,"allDay":true,"calendar":"Personal","calendarId":3,"undoUntil":1700086400000,"invitesSent":false,"note":""}""",
        )
        for ((payload, expected) in cases) {
            assertJsonSimilar(json(expected), ToolPayloads.encodeResult(payload))
        }
    }

    @Test
    fun `result encoding covers collection payloads`() {
        val notifications = NotificationsResultData(
            listOf(NotificationItemData("k", "com.example", "Example", "Hello", "World", 1L, false, true)),
            total = 1,
        )
        assertJsonSimilar(
            json(
                """{"notifications":[{"key":"k","package":"com.example","app":"Example","title":"Hello","text":"World","postedAt":1,"ongoing":false,"clearable":true}],"total":1}""",
            ),
            ToolPayloads.encodeResult(notifications),
        )
        val reminders = RemindersResultData(
            listOf(ReminderItemData(4L, "timer", 1_700_000_000_000L, "12:30", "pasta", emptyList())),
        )
        assertJsonSimilar(
            json(
                """{"reminders":[{"id":4,"kind":"timer","triggerAt":1700000000000,"at":"12:30","label":"pasta","days":[]}]}""",
            ),
            ToolPayloads.encodeResult(reminders),
        )
        val reminderTasks = ReminderListResultData(
            listOf(ReminderTaskData(9L, "Call the landlord", "Ask", 1_700_000_000_000L, "today 17:00", "task", false)),
        )
        assertJsonSimilar(
            json(
                """{"reminders":[{"id":9,"text":"Call the landlord","note":"Ask","dueAt":1700000000000,"at":"today 17:00","kind":"task","done":false}]}""",
            ),
            ToolPayloads.encodeResult(reminderTasks),
        )
        val contacts = ContactsResultData(
            listOf(ContactItemData("Anna", listOf("+36301234567"), listOf("a@example.org"))),
        )
        assertJsonSimilar(
            json(
                """{"contacts":[{"name":"Anna","phones":["+36301234567"],"emails":["a@example.org"]}]}""",
            ),
            ToolPayloads.encodeResult(contacts),
        )
        val sms = SmsResultData(
            messages = listOf(SmsMessageData("Anna", "Hi", 1L, "1970-01-01 00:00")),
            conversations = listOf(SmsConversationData("Anna", 1L, "1970-01-01 00:00", 1)),
            matched = 1,
            total = 2,
            source = "inbox",
            shown = 1,
        )
        assertJsonSimilar(
            json(
                """{"messages":[{"from":"Anna","text":"Hi","at":1,"time":"1970-01-01 00:00"}],"conversations":[{"from":"Anna","lastAt":1,"time":"1970-01-01 00:00","count":1}],"matched":1,"total":2,"source":"inbox","shown":1}""",
            ),
            ToolPayloads.encodeResult(sms),
        )
        val hits = SpotifySearchResultData(
            configured = true,
            authenticated = true,
            query = "jazz",
            type = "album",
            count = 1,
            results = listOf(SpotifyHitData("album", "Kind of Blue", "Miles Davis", "", "spotify:album:1", "1")),
        )
        assertJsonSimilar(
            json(
                """{"configured":true,"authenticated":true,"query":"jazz","type":"album","count":1,"results":[{"type":"album","name":"Kind of Blue","artist":"Miles Davis","album":"","uri":"spotify:album:1","id":"1"}]}""",
            ),
            ToolPayloads.encodeResult(hits),
        )
        val status = SpotifyStatusResultData(
            configured = true,
            authenticated = false,
            activeDevice = null,
        )
        assertJsonSimilar(
            json(
                """{"configured":true,"authenticated":false,"activeDevice":null,"track":"","artist":"","album":"","uri":"","playing":false}""",
            ),
            ToolPayloads.encodeResult(status),
        )
    }

    @Test
    fun `call envelope decodes defensively`() {
        val call = ToolPayloads.call(
            json("""{"type":"call","callId":"c1","tool":"set_timer","args":{"seconds":90},"confirm":true}"""),
        )
        assertEquals("call", call.type)
        assertEquals("c1", call.callId)
        assertEquals("set_timer", call.tool)
        assertJsonSimilar(json("""{"seconds":90}"""), call.args)
        assertTrue(call.confirm)

        val empty = ToolPayloads.call(json("{}"))
        assertEquals("", empty.type)
        assertEquals("", empty.callId)
        assertEquals("", empty.tool)
        assertJsonSimilar(json("{}"), empty.args)
        assertTrue(!empty.confirm)

        assertEquals("hello", ToolPayloads.call(json("""{"type":"hello"}""")).type)
    }
}
