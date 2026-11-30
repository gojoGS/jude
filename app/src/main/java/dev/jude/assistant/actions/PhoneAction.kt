package dev.jude.assistant.actions


/**
 * One entry per phone action: the wire id the backend sends, the settings row, the transcript
 * noun, and whether a successful run stays silent. Dispatch, settings, and chips all read this,
 * and PhoneActionTest pins the ids to contracts' PhoneTools catalog.
 */
enum class PhoneAction(
    val id: String,
    val settingsLabel: String,
    val chipLabel: String,
    val description: String,
    val readOnly: Boolean = false,
) {
    SET_TIMER("set_timer", "Timers", "Timer", "Countdowns, with a notification when they finish."),
    SET_ALARM("set_alarm", "Alarms", "Alarm", "One-time or repeating alarms."),
    REMINDER_ADD(
        "reminder_add",
        "Add reminders and tasks",
        "Reminder",
        "Create a reminder or task with a note, a due time, and an optional repeat.",
    ),
    REMINDER_LIST(
        "reminder_list",
        "List reminders and tasks",
        "Reminders",
        "Read reminders and tasks by today, upcoming, overdue, or done.",
        readOnly = true,
    ),
    REMINDER_UPDATE(
        "reminder_update",
        "Edit reminders and tasks",
        "Edit reminder",
        "Change a reminder's text, note, due time, repeat, or done state.",
    ),
    REMINDER_DONE(
        "reminder_done",
        "Complete reminders and tasks",
        "Reminder done",
        "Mark a reminder or task done, or reopen it.",
    ),
    AUTOMATION_CREATE(
        "automation_create",
        "Create automations",
        "Automation",
        "Watch a time, notification, power, or Wi-Fi trigger and run one action.",
    ),
    AUTOMATION_LIST(
        "automation_list",
        "List automations",
        "Automations",
        "Read automations, their triggers, and their last run.",
        readOnly = true,
    ),
    AUTOMATION_UPDATE(
        "automation_update",
        "Edit automations",
        "Edit automation",
        "Change an automation's title, trigger, action, or enabled state.",
    ),
    AUTOMATION_PAUSE(
        "automation_pause",
        "Pause automations",
        "Automation pause",
        "Turn one automation off, or back on.",
    ),
    AUTOMATION_DELETE(
        "automation_delete",
        "Delete automations",
        "Delete automation",
        "Remove one automation and cancel its alarm.",
    ),
    CONTROL_TORCH("control_torch", "Flashlight", "Flashlight", "Turn the flashlight on or off."),
    SET_VOLUME("set_volume", "Volume", "Volume", "Media, ring, alarm, and notification volume."),
    OPEN_APP("open_app", "Open apps", "Open app", "Launch installed apps (Jude must be visible)."),
    OPEN_URL("open_url", "Open links", "Open link", "Open http or https links (Jude must be visible)."),
    TAKE_PHOTO("take_photo", "Take a photo", "Photo", "Open the camera; the photo is staged, never sent automatically."),
    SCREENSHOT("screenshot", "Screenshots", "Screenshot", "Capture one screen frame after Android's consent dialog; staged, never sent."),
    DEVICE_STATUS("device_status", "Read device status", "Device status", "Battery, network, volume, DND, screen state.", readOnly = true),
    LOCATION("location", "Location", "Location", "Latitude, longitude, and a street address when available.", readOnly = true),
    LIST_REMINDERS("list_reminders", "List reminders", "Reminders", "Read the timers and alarms Jude scheduled.", readOnly = true),
    CANCEL_REMINDER("cancel_reminder", "Cancel reminders", "Cancel reminder", "Cancel a scheduled timer or alarm."),
    LIST_NOTIFICATIONS(
        "list_notifications",
        "Read notifications",
        "Notifications",
        "Read active notifications. Needs notification access.",
        readOnly = true,
    ),
    READ_SMS(
        "read_sms",
        "Read texts",
        "Texts",
        "Read the SMS inbox (needs SMS access) or texts captured from notifications. Never sends.",
        readOnly = true,
    ),
    CALENDAR_EVENTS(
        "calendar_events",
        "Read calendar",
        "Calendar",
        "Read the phone calendar. Read-only; never creates or changes events.",
        readOnly = true,
    ),
    CREATE_EVENT(
        "create_event",
        "Add calendar events",
        "Event",
        "Add an event; emails are invited when the calendar app syncs, if the account allows; other names go in the description.",
    ),
    UPDATE_EVENT(
        "update_event",
        "Change calendar events",
        "Event",
        "Change one event's title, time, place, or notes. Asks before changing it.",
    ),
    DELETE_EVENT(
        "delete_event",
        "Delete calendar events",
        "Event",
        "Delete one event or one occurrence by its start time, after asking. Only whole-event deletes can be undone, within 24 hours.",
    ),
    UNDO_EVENT_DELETE(
        "undo_event_delete",
        "Undo calendar deletes",
        "Event",
        "Put back an event deleted in the last 24 hours.",
    ),
    DISMISS_NOTIFICATION(
        "dismiss_notification",
        "Dismiss notifications",
        "Dismiss notification",
        "Dismiss a clearable notification. Needs notification access.",
    ),
    REPLY_NOTIFICATION(
        "reply_notification",
        "Quick replies",
        "Quick reply",
        "Send one short reply through a notification's own reply action. Asks before sending.",
    ),
    MEDIA_STATUS("media_status", "Now playing", "Now playing", "See what is playing and which controls it offers.", readOnly = true),
    MEDIA_CONTROL("media_control", "Media controls", "Media", "Play, pause, skip, or stop the current media session."),
    SET_DND("set_dnd", "Do Not Disturb", "Do Not Disturb", "Change Do Not Disturb. Asks before changing it."),
    SEARCH_CONTACTS(
        "search_contacts",
        "Search contacts",
        "Contacts",
        "Look up names, phone numbers, and email addresses.",
        readOnly = true,
    ),
    CALL_CONTACT("call_contact", "Calls", "Call", "Place a call after you approve it."),
    COMPOSE_SMS("compose_sms", "Compose messages", "Message", "Open a prefilled message. Never sends it."),
    COMPOSE_EMAIL("compose_email", "Compose email", "Email", "Open a prefilled email. Never sends it."),
    OPEN_MAPS("open_maps", "Maps", "Maps", "Open a map search or start navigation (Jude must be visible)."),
    SPOTIFY_STATUS(
        "spotify_status",
        "Spotify status",
        "Spotify status",
        "Check the Spotify connection and the current track.",
        readOnly = true,
    ),
    SPOTIFY_SEARCH("spotify_search", "Spotify search", "Spotify search", "Search Spotify, or open its search screen when not connected."),
    SPOTIFY_PLAY("spotify_play", "Spotify playback", "Spotify", "Start a track, album, or artist. Needs a connected Spotify account."),
    SPOTIFY_PAUSE("spotify_pause", "Pause Spotify", "Spotify", "Pause whatever Spotify is playing."),
    SPOTIFY_NEXT("spotify_next", "Skip Spotify track", "Spotify", "Skip to the next Spotify track."),
    SPOTIFY_PREVIOUS("spotify_previous", "Previous Spotify track", "Spotify", "Go back to the previous Spotify track."),
    SPOTIFY_OPEN("spotify_open", "Open Spotify", "Spotify", "Open the Spotify app or a Spotify search (Jude must be visible)."),
    REQUEST_CONFIRMATION(
        "request_confirmation",
        "Confirmation prompts",
        "Confirmation",
        "Ask before sensitive actions. Never disabled by the agent.",
    ),
    ;

    companion object {
        private val byId = entries.associateBy { it.id }

        /** Null for an id the installed backend knows and this build does not. */
        fun fromId(id: String): PhoneAction? = byId[id]
    }
}
