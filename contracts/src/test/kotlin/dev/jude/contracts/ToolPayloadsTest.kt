package dev.jude.contracts

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins every typed payload to the wire the app already writes. If a key or value type changes, one
 * of these tests fails before an older phone and a newer backend can disagree at runtime.
 */
class ToolPayloadsTest {

    private val argsSamples: List<Pair<String, ToolArgs>> = listOf(
        "set_timer" to SetTimerArgs(seconds = 90, label = "pasta"),
        "set_alarm" to SetAlarmArgs(hour = 7, minute = 30, label = "Work", days = listOf(2, 3, 4, 5, 6)),
        "reminder_add" to ReminderAddArgs(
            text = "Call the landlord",
            note = "Ask about the boiler",
            kind = "task",
            dueAt = "2026-11-26T17:00:00+01:00",
            days = listOf(5),
        ),
        "reminder_list" to ReminderListArgs(filter = "today", limit = 5),
        "reminder_update" to ReminderUpdateArgs(
            id = 9L,
            text = "New text",
            note = "New note",
            inMinutes = 30,
            days = listOf(2),
            done = true,
        ),
        "reminder_done" to ReminderDoneArgs(id = 9L, done = true),
        "control_torch" to ControlTorchArgs(on = true),
        "set_volume" to SetVolumeArgs(stream = "media", percent = 40),
        "open_app" to OpenAppArgs(name = "Spotify"),
        "open_url" to OpenUrlArgs(url = "https://example.org"),
        "device_status" to NoArgs,
        "list_reminders" to NoArgs,
        "cancel_reminder" to CancelReminderArgs(id = 7L),
        "list_notifications" to ListNotificationsArgs(limit = 5),
        "read_sms" to ReadSmsArgs(contact = "Anna", query = "train", limit = 3),
        "dismiss_notification" to DismissNotificationArgs(key = "0|com.example|1|null|10"),
        "reply_notification" to ReplyNotificationArgs(
            key = "0|com.example|1|null|10",
            text = "running late",
        ),
        "media_status" to NoArgs,
        "media_control" to MediaControlArgs(action = "next"),
        "set_dnd" to SetDndArgs(mode = "priority"),
        "search_contacts" to SearchContactsArgs(query = "Anna", limit = 4),
        "call_contact" to CallContactArgs(name = "Anna", number = "+36301234567"),
        "compose_sms" to ComposeSmsArgs(name = "Anna", number = "", body = "On my way"),
        "compose_email" to ComposeEmailArgs(to = "a@example.org", subject = "Hi", body = "Hello"),
        "open_maps" to OpenMapsArgs(query = "coffee", navigate = true, mode = "walking"),
        "spotify_status" to NoArgs,
        "spotify_search" to SpotifySearchArgs(query = "jazz", type = "album", limit = 7),
        "spotify_play" to SpotifyPlayArgs(query = "jazz", uri = ""),
        "spotify_pause" to NoArgs,
        "spotify_next" to NoArgs,
        "spotify_previous" to NoArgs,
        "spotify_open" to SpotifyOpenArgs(query = "jazz"),
        "request_confirmation" to RequestConfirmationArgs(
            title = "Send the invoice",
            message = "This sends the email.",
            kind = "Email",
            fields = listOf(ToolField("To", "a@example.org"), ToolField("Subject", "Invoice")),
            note = "This cannot be undone.",
            allowLabel = "Send",
        ),
        "create_event" to CreateEventArgs(
            title = "Vet appointment",
            start = "2026-02-01T09:00:00+01:00",
            end = "2026-02-01T09:30:00+01:00",
            location = "Clinic",
            description = "Bring the forms",
            calendarId = 3L,
            calendarName = "Personal",
            attendees = "Anna",
        ),
        "update_event" to UpdateEventArgs(
            id = 7L,
            title = "Vet appointment",
            start = "2026-02-01T16:00:00+01:00",
            durationMinutes = 45,
            location = "New clinic",
        ),
        "delete_event" to DeleteEventArgs(id = 7L, title = "Vet appointment", scope = "all"),
        "undo_event_delete" to UndoEventDeleteArgs(id = 7L),
    )

    private val resultSamples: List<Pair<String, ToolResult>> = listOf(
        "request_confirmation" to ConfirmationResult(
            allowed = true,
            title = "Send the invoice",
            message = "This sends the email.",
            kind = "Email",
            fields = listOf(ToolField("To", "a@example.org")),
            note = "This cannot be undone.",
            allowLabel = "Send",
        ),
        "set_timer" to TimerResult(id = 4L, triggerAt = 1_700_000_000_000L, exact = true, notifications = true),
        "set_alarm" to AlarmResult(
            id = 8L,
            triggerAt = 1_700_000_000_000L,
            hour = 7,
            minute = 30,
            days = listOf(2, 3),
            exact = false,
            notifications = true,
        ),
        "reminder_add" to ReminderChangeResult(
            id = 9L,
            text = "Call the landlord",
            note = "Ask about the boiler",
            dueAt = 1_700_000_000_000L,
            at = "today 17:00",
            kind = "task",
            done = false,
        ),
        "reminder_list" to ReminderListResult(
            listOf(
                ReminderTaskItem(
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
        "reminder_update" to ReminderChangeResult(id = 9L, text = "New text", kind = "task"),
        "reminder_done" to ReminderChangeResult(id = 9L, text = "New text", kind = "task", done = true),
        "list_reminders" to RemindersResult(
            listOf(
                ReminderItem(
                    id = 4L,
                    kind = "timer",
                    triggerAt = 1_700_000_000_000L,
                    at = "12:30",
                    label = "pasta",
                    days = emptyList(),
                ),
            ),
        ),
        "control_torch" to TorchResult(on = true),
        "set_volume" to VolumeResult(stream = "media", requestedPercent = 40, actualPercent = 40, verified = true),
        "open_app" to OpenAppResult(packageName = "com.spotify.music", label = "Spotify"),
        "open_url" to OpenUrlResult(url = "https://example.org"),
        "list_notifications" to NotificationsResult(
            notifications = listOf(
                NotificationItem(
                    key = "0|com.example|1|null|10",
                    packageName = "com.example",
                    app = "Example",
                    title = "Hello",
                    text = "World",
                    postedAt = 1_700_000_000_000L,
                    ongoing = false,
                    clearable = true,
                ),
            ),
            total = 1,
        ),
        "dismiss_notification" to DismissNotificationResult(
            key = "0|com.example|1|null|10",
            packageName = "com.example",
            app = "Example",
        ),
        "reply_notification" to ReplyNotificationResult(
            key = "0|com.example|1|null|10",
            packageName = "com.example",
            app = "Example",
        ),
        "media_status" to MediaStatusResult(
            packageName = "com.spotify.music",
            app = "Spotify",
            title = "Song",
            artist = "Artist",
            album = "Album",
            playing = true,
            controls = MediaControls(play = true, pause = true, next = true, previous = true, stop = true),
        ),
        "media_control" to MediaControlResult(
            action = "pause",
            packageName = "com.spotify.music",
            app = "Spotify",
            playing = false,
        ),
        "set_dnd" to DndResult(requested = "priority", actual = "priority", verified = true),
        "search_contacts" to ContactsResult(
            listOf(ContactItem(name = "Anna", phones = listOf("+36301234567"), emails = listOf("a@example.org"))),
        ),
        "call_contact" to CallResult(name = "Anna", number = "+36301234567"),
        "compose_sms" to ComposeSmsResult(number = "+36301234567", hasBody = true),
        "compose_email" to ComposeEmailResult(to = "a@example.org", hasSubject = true, hasBody = true),
        "open_maps" to MapsResult(query = "coffee", navigate = true, mode = "walking"),
        "spotify_status" to SpotifyStatusResult(
            configured = true,
            authenticated = true,
            activeDevice = SpotifyDevice("device", "Pixel", "phone", 60),
            track = "Song",
            artist = "Artist",
            album = "Album",
            uri = "spotify:track:1",
            playing = true,
        ),
        "spotify_search" to SpotifySearchResult(
            configured = true,
            authenticated = true,
            query = "jazz",
            type = "album",
            count = 1,
            results = listOf(SpotifyHit("album", "Kind of Blue", "Miles Davis", "", "spotify:album:1", "1")),
        ),
        "spotify_play" to SpotifyPlaybackResult(
            playing = true,
            track = "Song",
            artist = "Artist",
            album = "Album",
            uri = "spotify:track:1",
            activeDevice = SpotifyDevice("device", "Pixel", "phone", 60),
            requestedUri = "spotify:track:1",
            requestedType = "track",
            verified = true,
        ),
        "spotify_pause" to SpotifyPlaybackResult(
            playing = false,
            track = "Song",
            artist = "Artist",
            album = "Album",
            uri = "spotify:track:1",
            action = "pause",
            verified = true,
        ),
        "spotify_next" to SpotifyPlaybackResult(action = "next", verified = true),
        "spotify_previous" to SpotifyPlaybackResult(action = "previous", verified = true),
        "spotify_open" to SpotifyOpenResult(opened = true, packageName = "com.spotify.music"),
        "read_sms" to SmsResult(
            messages = listOf(SmsMessageItem(from = "Anna", text = "Hi", at = 1L, time = "1970-01-01 00:00")),
            conversations = listOf(SmsConversationItem(from = "Anna", lastAt = 1L, time = "1970-01-01 00:00", count = 1)),
            matched = 1,
            total = 2,
            source = "inbox",
            shown = 1,
        ),
        "device_status" to DeviceStatusResult(
            time = "2026-11-24 10:00:00",
            timezone = "Europe/Budapest",
            batteryPercent = 80,
            charging = true,
            network = NetworkInfo("wifi", true),
            volumes = VolumeLevels(media = 40, ring = 50, alarm = 60, notification = 70),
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
        "create_event" to CalendarWriteResult(
            id = 12L,
            title = "Vet appointment",
            action = "created",
            start = "2026-02-01T09:00:00+01:00",
            end = "2026-02-01T09:30:00+01:00",
            startAt = 1_769_936_400_000L,
            endAt = 1_769_938_200_000L,
            allDay = false,
            calendar = "Personal",
            calendarId = 3L,
            invitesSent = false,
            note = "Invited by email; the calendar app sends when it syncs.",
        ),
        "update_event" to CalendarWriteResult(
            id = 7L,
            title = "Vet appointment",
            action = "updated",
            start = "2026-02-01T16:00:00+01:00",
            end = "2026-02-01T16:45:00+01:00",
            startAt = 1_769_961_600_000L,
            endAt = 1_769_964_300_000L,
            calendar = "Personal",
            calendarId = 3L,
        ),
        "delete_event" to CalendarWriteResult(
            id = 7L,
            title = "Vet appointment",
            action = "deleted",
            allDay = true,
            start = "2026-02-01",
            end = "2026-02-02",
            calendar = "Personal",
            calendarId = 3L,
            undoUntil = 1_769_961_600_000L,
        ),
        "undo_event_delete" to CalendarWriteResult(
            id = 21L,
            title = "Vet appointment",
            action = "restored",
            calendar = "Personal",
            calendarId = 3L,
        ),
    )

    @Test
    fun `every args type round-trips`() {
        for ((tool, sample) in argsSamples) {
            val json = ToolWire.encodeArgs(sample)
            assertEquals(sample, ToolWire.decodeArgs(tool, json), tool)
        }
    }

    @Test
    fun `every result type round-trips`() {
        for ((tool, sample) in resultSamples) {
            val json = ToolWire.encodeResult(sample)
            val serializer = assertNotNull(ToolWire.resultSerializer(tool), tool)
            assertEquals(sample, JudeJson.decodeFromJsonElement(serializer, json), tool)
        }
    }

    /** Literal keys the app writes today, without the app-side codec's help. */
    @Test
    fun `decodes the literal args wire keys`() {
        assertIs<SetTimerArgs>(
            ToolWire.decodeArgs("set_timer", JudeJson.parseToJsonElement("""{"seconds":90,"label":"pasta"}""")),
        )
        assertEquals(
            SetAlarmArgs(hour = 7, minute = 30, label = "Work", days = listOf(2, 3)),
            ToolWire.decodeArgs(
                "set_alarm",
                JudeJson.parseToJsonElement("""{"hour":7,"minute":30,"label":"Work","days":[2,3]}"""),
            ),
        )
        assertEquals(
            ControlTorchArgs(on = true),
            ToolWire.decodeArgs("control_torch", JudeJson.parseToJsonElement("""{"on":true}""")),
        )
        assertEquals(
            SetVolumeArgs(stream = "media", percent = 40),
            ToolWire.decodeArgs("set_volume", JudeJson.parseToJsonElement("""{"stream":"media","percent":40}""")),
        )
        assertEquals(
            OpenAppArgs(name = "Spotify"),
            ToolWire.decodeArgs("open_app", JudeJson.parseToJsonElement("""{"name":"Spotify"}""")),
        )
        assertEquals(
            OpenUrlArgs(url = "https://example.org"),
            ToolWire.decodeArgs("open_url", JudeJson.parseToJsonElement("""{"url":"https://example.org"}""")),
        )
        assertEquals(
            CancelReminderArgs(id = 7L),
            ToolWire.decodeArgs("cancel_reminder", JudeJson.parseToJsonElement("""{"id":7}""")),
        )
        assertEquals(
            ListNotificationsArgs(limit = 5),
            ToolWire.decodeArgs("list_notifications", JudeJson.parseToJsonElement("""{"limit":5}""")),
        )
        assertEquals(
            ReadSmsArgs(contact = "Anna", query = "train", limit = 3),
            ToolWire.decodeArgs(
                "read_sms",
                JudeJson.parseToJsonElement("""{"contact":"Anna","query":"train","limit":3}"""),
            ),
        )
        assertEquals(
            DismissNotificationArgs(key = "k"),
            ToolWire.decodeArgs("dismiss_notification", JudeJson.parseToJsonElement("""{"key":"k"}""")),
        )
        assertEquals(
            ReplyNotificationArgs(key = "k", text = "running late"),
            ToolWire.decodeArgs(
                "reply_notification",
                JudeJson.parseToJsonElement("""{"key":"k","text":"running late"}"""),
            ),
        )
        assertEquals(
            MediaControlArgs(action = "next"),
            ToolWire.decodeArgs("media_control", JudeJson.parseToJsonElement("""{"action":"next"}""")),
        )
        assertEquals(
            SetDndArgs(mode = "priority"),
            ToolWire.decodeArgs("set_dnd", JudeJson.parseToJsonElement("""{"mode":"priority"}""")),
        )
        assertEquals(
            SearchContactsArgs(query = "Anna", limit = 4),
            ToolWire.decodeArgs("search_contacts", JudeJson.parseToJsonElement("""{"query":"Anna","limit":4}""")),
        )
        assertEquals(
            CallContactArgs(name = "Anna", number = "+36301234567"),
            ToolWire.decodeArgs(
                "call_contact",
                JudeJson.parseToJsonElement("""{"name":"Anna","number":"+36301234567"}"""),
            ),
        )
        assertEquals(
            ComposeSmsArgs(name = "", number = "+36301234567", body = "On my way"),
            ToolWire.decodeArgs(
                "compose_sms",
                JudeJson.parseToJsonElement("""{"name":"","number":"+36301234567","body":"On my way"}"""),
            ),
        )
        assertEquals(
            ComposeEmailArgs(to = "a@example.org", subject = "Hi", body = "Hello"),
            ToolWire.decodeArgs(
                "compose_email",
                JudeJson.parseToJsonElement("""{"to":"a@example.org","subject":"Hi","body":"Hello"}"""),
            ),
        )
        assertEquals(
            OpenMapsArgs(query = "coffee", navigate = true, mode = "walking"),
            ToolWire.decodeArgs(
                "open_maps",
                JudeJson.parseToJsonElement("""{"query":"coffee","navigate":true,"mode":"walking"}"""),
            ),
        )
        assertEquals(
            SpotifySearchArgs(query = "jazz", type = "album", limit = 7),
            ToolWire.decodeArgs(
                "spotify_search",
                JudeJson.parseToJsonElement("""{"query":"jazz","type":"album","limit":7}"""),
            ),
        )
        assertEquals(
            SpotifyPlayArgs(query = "jazz", uri = ""),
            ToolWire.decodeArgs("spotify_play", JudeJson.parseToJsonElement("""{"query":"jazz","uri":""}""")),
        )
        assertEquals(
            SpotifyOpenArgs(query = "jazz"),
            ToolWire.decodeArgs("spotify_open", JudeJson.parseToJsonElement("""{"query":"jazz"}""")),
        )
        assertEquals(
            RequestConfirmationArgs(
                title = "Send",
                message = "Now?",
                kind = "Email",
                fields = listOf(ToolField("To", "a@example.org")),
                note = "Cannot undo.",
                allowLabel = "Send",
            ),
            ToolWire.decodeArgs(
                "request_confirmation",
                JudeJson.parseToJsonElement(
                    """{"title":"Send","message":"Now?","kind":"Email","fields":[{"label":"To","value":"a@example.org"}],"note":"Cannot undo.","allowLabel":"Send"}""",
                ),
            ),
        )
        assertEquals(NoArgs, ToolWire.decodeArgs("device_status", JsonObject(emptyMap())))
        assertEquals(
            CreateEventArgs(
                title = "Vet appointment",
                start = "2026-02-01",
                end = "2026-02-02",
                location = "Clinic",
                allDay = true,
                calendarName = "Personal",
                attendees = "Anna",
            ),
            ToolWire.decodeArgs(
                "create_event",
                JudeJson.parseToJsonElement(
                    """{"title":"Vet appointment","start":"2026-02-01","end":"2026-02-02","all_day":true,"location":"Clinic","calendarName":"Personal","attendees":"Anna"}""",
                ),
            ),
        )
        assertEquals(
            UpdateEventArgs(id = 7L, start = "2026-02-01T16:00:00+01:00", durationMinutes = 45),
            ToolWire.decodeArgs(
                "update_event",
                JudeJson.parseToJsonElement(
                    """{"id":7,"start":"2026-02-01T16:00:00+01:00","durationMinutes":45}""",
                ),
            ),
        )
        assertEquals(
            DeleteEventArgs(id = 7L, scope = "single", instanceStart = 1_769_936_400_000L),
            ToolWire.decodeArgs(
                "delete_event",
                JudeJson.parseToJsonElement(
                    """{"id":7,"scope":"single","instanceStart":1769936400000}""",
                ),
            ),
        )
        assertEquals(
            UndoEventDeleteArgs(id = 7L),
            ToolWire.decodeArgs("undo_event_delete", JudeJson.parseToJsonElement("""{"id":7}""")),
        )
    }

    @Test
    fun `decodes the literal result wire keys`() {
        assertEquals(
            ConfirmationResult(allowed = true, title = "Send", message = "", kind = "", fields = emptyList(), note = "", allowLabel = "Send"),
            ToolWire.decodeResult(
                "request_confirmation",
                JudeJson.parseToJsonElement(
                    """{"allowed":true,"title":"Send","message":"","kind":"","fields":[],"note":"","allowLabel":"Send"}""",
                ),
            ),
        )
        assertEquals(
            TimerResult(id = 4L, triggerAt = 1_700_000_000_000L, exact = true, notifications = true),
            ToolWire.decodeResult(
                "set_timer",
                JudeJson.parseToJsonElement("""{"id":4,"kind":"timer","triggerAt":1700000000000,"exact":true,"notifications":true}"""),
            ),
        )
        assertEquals(
            AlarmResult(
                id = 8L,
                triggerAt = 1_700_000_000_000L,
                hour = 7,
                minute = 30,
                days = listOf(2, 3),
                notifications = true,
            ),
            ToolWire.decodeResult(
                "set_alarm",
                JudeJson.parseToJsonElement(
                    """{"id":8,"kind":"alarm","triggerAt":1700000000000,"hour":7,"minute":30,"days":[2,3],"exact":false,"notifications":true}""",
                ),
            ),
        )
        assertEquals(
            TorchResult(on = true),
            ToolWire.decodeResult("control_torch", JudeJson.parseToJsonElement("""{"on":true}""")),
        )
        assertEquals(
            VolumeResult(stream = "media", requestedPercent = 40, actualPercent = 40, verified = true),
            ToolWire.decodeResult(
                "set_volume",
                JudeJson.parseToJsonElement("""{"stream":"media","requestedPercent":40,"actualPercent":40,"verified":true}"""),
            ),
        )
        assertEquals(
            OpenAppResult(packageName = "com.spotify.music", label = "Spotify"),
            ToolWire.decodeResult(
                "open_app",
                JudeJson.parseToJsonElement("""{"package":"com.spotify.music","label":"Spotify"}"""),
            ),
        )
        assertEquals(
            OpenUrlResult(url = "https://example.org"),
            ToolWire.decodeResult("open_url", JudeJson.parseToJsonElement("""{"url":"https://example.org"}""")),
        )
        assertEquals(
            DndResult(requested = "priority", actual = "priority", verified = true),
            ToolWire.decodeResult(
                "set_dnd",
                JudeJson.parseToJsonElement("""{"requested":"priority","actual":"priority","verified":true}"""),
            ),
        )
        assertEquals(
            CallResult(name = "Anna", number = "+36301234567"),
            ToolWire.decodeResult(
                "call_contact",
                JudeJson.parseToJsonElement("""{"name":"Anna","number":"+36301234567"}"""),
            ),
        )
        assertEquals(
            ComposeSmsResult(number = "+36301234567", hasBody = true),
            ToolWire.decodeResult(
                "compose_sms",
                JudeJson.parseToJsonElement("""{"number":"+36301234567","hasBody":true}"""),
            ),
        )
        assertEquals(
            ComposeEmailResult(to = "a@example.org", hasSubject = true, hasBody = true),
            ToolWire.decodeResult(
                "compose_email",
                JudeJson.parseToJsonElement("""{"to":"a@example.org","hasSubject":true,"hasBody":true}"""),
            ),
        )
        assertEquals(
            MapsResult(query = "coffee", navigate = true, mode = "walking"),
            ToolWire.decodeResult(
                "open_maps",
                JudeJson.parseToJsonElement("""{"query":"coffee","navigate":true,"mode":"walking"}"""),
            ),
        )
        assertEquals(
            SpotifyOpenResult(opened = true, packageName = "com.spotify.music"),
            ToolWire.decodeResult(
                "spotify_open",
                JudeJson.parseToJsonElement("""{"opened":true,"package":"com.spotify.music"}"""),
            ),
        )
        assertEquals(
            SpotifySearchResult(
                configured = false,
                authenticated = false,
                query = "jazz",
                opened = true,
            ),
            ToolWire.decodeResult(
                "spotify_search",
                JudeJson.parseToJsonElement("""{"opened":true,"query":"jazz","configured":false,"authenticated":false}"""),
            ),
        )
        assertEquals(
            SpotifyPlaybackResult(
                playing = true,
                track = "Song",
                artist = "Artist",
                album = "Album",
                uri = "spotify:track:1",
                action = "pause",
                verified = true,
            ),
            ToolWire.decodeResult(
                "spotify_pause",
                JudeJson.parseToJsonElement(
                    """{"playing":true,"track":"Song","artist":"Artist","album":"Album","uri":"spotify:track:1","activeDevice":null,"action":"pause","verified":true}""",
                ),
            ),
        )
        assertEquals(
            MediaControlResult(action = "pause", packageName = "com.spotify.music", app = "Spotify", playing = false),
            ToolWire.decodeResult(
                "media_control",
                JudeJson.parseToJsonElement(
                    """{"action":"pause","package":"com.spotify.music","app":"Spotify","playing":false}""",
                ),
            ),
        )
        assertEquals(
            MediaStatusResult(playing = false, controls = MediaControls()),
            ToolWire.decodeResult(
                "media_status",
                JudeJson.parseToJsonElement("""{"playing":false,"controls":{}}"""),
            ),
        )
        assertEquals(
            NotificationsResult(
                notifications = listOf(
                    NotificationItem(
                        key = "k",
                        packageName = "com.example",
                        app = "Example",
                        title = "Hello",
                        text = "World",
                        postedAt = 1L,
                        ongoing = false,
                        clearable = true,
                    ),
                ),
                total = 1,
            ),
            ToolWire.decodeResult(
                "list_notifications",
                JudeJson.parseToJsonElement(
                    """{"notifications":[{"key":"k","package":"com.example","app":"Example","title":"Hello","text":"World","postedAt":1,"ongoing":false,"clearable":true}],"total":1}""",
                ),
            ),
        )
        assertEquals(
            DismissNotificationResult(key = "k", packageName = "com.example", app = "Example"),
            ToolWire.decodeResult(
                "dismiss_notification",
                JudeJson.parseToJsonElement("""{"key":"k","package":"com.example","app":"Example"}"""),
            ),
        )
        assertEquals(
            ReplyNotificationResult(key = "k", packageName = "com.example", app = "Example"),
            ToolWire.decodeResult(
                "reply_notification",
                JudeJson.parseToJsonElement("""{"key":"k","package":"com.example","app":"Example"}"""),
            ),
        )
        assertEquals(
            ContactsResult(listOf(ContactItem("Anna", listOf("+36301234567"), listOf("a@example.org")))),
            ToolWire.decodeResult(
                "search_contacts",
                JudeJson.parseToJsonElement(
                    """{"contacts":[{"name":"Anna","phones":["+36301234567"],"emails":["a@example.org"]}]}""",
                ),
            ),
        )
    }

    @Test
    fun `unknown tools stay decodable as absent`() {
        assertNull(ToolWire.decodeArgs("future_tool", JsonObject(emptyMap())))
        assertNull(ToolWire.decodeResult("future_tool", JsonObject(emptyMap())))
    }

    @Test
    fun `the webhook hook payloads round-trip`() {
        val args = AutomationHookArgs(id = 42L, text = "Build 7 failed")
        assertEquals(args, ToolWire.decodeArgs(AutomationHook.TOOL, ToolWire.encodeArgs(args)))

        val result = AutomationHookResult(
            accepted = true,
            code = AutomationHook.ACCEPTED,
            status = "Ran",
            message = "Ran it",
        )
        assertEquals(
            result,
            ToolWire.decodeResult(AutomationHook.TOOL, ToolWire.encodeResult(result)),
        )
        assertNotNull(ToolWire.argsSerializer(AutomationHook.TOOL))
        assertNotNull(ToolWire.resultSerializer(AutomationHook.TOOL))
    }

    @Test
    fun `the catalog maps every advertised tool`() {
        val noArgs = setOf(
            "device_status",
            "list_reminders",
            "media_status",
            "spotify_status",
            "spotify_pause",
            "spotify_next",
            "spotify_previous",
        )
        for (tool in PhoneTools.all.map { it.name }) {
            assertNotNull(ToolWire.argsSerializer(tool), "args serializer missing for $tool")
        }
        assertTrue(noArgs.all { ToolWire.decodeArgs(it, JsonObject(emptyMap())) == NoArgs })
    }
}
