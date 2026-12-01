package dev.jude.contracts

/**
 * Catalog exposed to the `jude` agent over MCP as `phone_<name>`. Shared with the app so the schemas
 * the model reads cannot drift from the actions the phone validates. A tool with [ToolDefinition.confirm]
 * asks the phone for an Allow / Cancel sheet before executing.
 */
// One entry per phone tool, each validated against the action it drives. The size is the catalogue,
// not branching logic; splitting it would scatter the tool schema the model reads.
@Suppress("LargeClass")
object PhoneTools {
    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "set_timer",
            description =
                "Start a countdown timer owned by Jude. It fires with a notification even when the app is in " +
                    "the background or the screen is off. Returns a reminder id for cancellation.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "seconds" to Schemas.int(description = "Timer length in seconds.", minimum = 1, maximum = 86400),
                    "label" to Schemas.str(description = "Optional short label, e.g. \"pasta\".", maxLength = 80),
                ),
                required = listOf("seconds"),
            ),
        ),
        ToolDefinition(
            name = "set_alarm",
            description =
                "Create a Jude-owned alarm with a notification. Uses 24-hour local time. Optional days repeat " +
                    "the alarm; 1=Sunday, 2=Monday, ... 7=Saturday (Calendar constants). Works in the background.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "hour" to Schemas.int(minimum = 0, maximum = 23),
                    "minute" to Schemas.int(minimum = 0, maximum = 59),
                    "label" to Schemas.str(maxLength = 80),
                    "days" to Schemas.intArray(
                        description = "Repeat days; omit for a one-time alarm.",
                        minimum = 1,
                        maximum = 7,
                    ),
                ),
                required = listOf("hour", "minute"),
            ),
        ),
        ToolDefinition(
            name = "reminder_add",
            description =
                "Create a reminder or task owned by Jude, with the user's wording, a note for context, and " +
                    "a due time. It notifies even when the app is in the background. Use it for anything the " +
                    "user wants to remember or finish; use set_timer for a countdown and set_alarm for a " +
                    "clock alarm. Optional days repeat the reminder (1=Sunday … 7=Saturday). Returns the id.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "text" to Schemas.str(
                        description = "What to remember, in the user's words.",
                        minLength = 1,
                        maxLength = 200,
                    ),
                    "note" to Schemas.str(
                        description = "Optional context, e.g. the phone number or why it matters.",
                        maxLength = 1000,
                    ),
                    "kind" to Schemas.str(
                        enum = listOf("task", "alarm", "timer"),
                        description = "Reminder kind (default task).",
                    ),
                    "dueAt" to Schemas.str(
                        description =
                            "When it is due as RFC3339 with an offset, e.g. 2026-11-26T17:00:00+01:00. " +
                                "Use this for a date the user named; use inMinutes for a relative time.",
                        maxLength = 64,
                    ),
                    "inMinutes" to Schemas.int(
                        description = "Due this many minutes from now, when dueAt is absent.",
                        minimum = 1,
                        maximum = 525600,
                    ),
                    "days" to Schemas.intArray(
                        description = "Repeat days; omit for a one-shot reminder.",
                        minimum = 1,
                        maximum = 7,
                    ),
                ),
                required = listOf("text"),
            ),
        ),
        ToolDefinition(
            name = "reminder_list",
            description =
                "List reminders and tasks (not running timers), in due order, with text, due time, kind, " +
                    "and done. filter today, upcoming, overdue, done, or all. Use it before answering " +
                    "\"what's on my plate today?\" instead of guessing.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "filter" to Schemas.str(
                        enum = listOf("today", "upcoming", "overdue", "done", "all"),
                        description = "Which group to return (default all).",
                    ),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = 100,
                        description = "Maximum reminders to return (default 20).",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "reminder_update",
            description =
                "Edit one reminder by id instead of creating a duplicate: change its text, note, due time, " +
                    "repeat days, or done state. A new due time as RFC3339 with an offset, or inMinutes from " +
                    "now. Omitted fields keep their current value.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Reminder id."),
                    "text" to Schemas.str(
                        description = "New text, in the user's words.",
                        minLength = 1,
                        maxLength = 200,
                    ),
                    "note" to Schemas.str(description = "New note.", maxLength = 1000),
                    "dueAt" to Schemas.str(
                        description = "New due time as RFC3339 with an offset.",
                        maxLength = 64,
                    ),
                    "inMinutes" to Schemas.int(
                        description = "New due time this many minutes from now.",
                        minimum = 1,
                        maximum = 525600,
                    ),
                    "days" to Schemas.intArray(
                        description = "New repeat days; an empty array stops repeating.",
                        minimum = 1,
                        maximum = 7,
                    ),
                    "done" to Schemas.bool(description = "Mark it done or reopen it."),
                ),
                required = listOf("id"),
            ),
        ),
        ToolDefinition(
            name = "reminder_done",
            description =
                "Mark a reminder or task done, or reopen it. A done reminder stops notifying and stays " +
                    "visible under Done until it is deleted.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Reminder id."),
                    "done" to Schemas.bool(description = "True to complete it, false to reopen it."),
                ),
                required = listOf("id", "done"),
            ),
        ),
        ToolDefinition(
            name = "automation_create",
            description =
                "Create an automation owned by the phone: one trigger (a time, a notification from one app, " +
                    "charging/battery, a Wi-Fi network, a calendar event, a place, an inbound webhook, or " +
                    "manual) runs one action (post a notification, ask Jude a prompt, or run one phone " +
                    "tool). It runs with the server off except the prompt action, which needs the backend. " +
                    "Each automation runs at most ${AutomationLimits.DAILY_CAP} times a day, at most once per " +
                    "${AutomationLimits.COOLDOWN_MS / 60_000} minutes, and never from the notification it " +
                    "posts itself. Time triggers use this phone's local clock. Returns the id.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "title" to Schemas.str(
                        description = "Short name shown in Automations, e.g. \"Morning brief\".",
                        minLength = 1,
                        maxLength = AutomationLimits.TITLE_MAX,
                    ),
                    "trigger" to Schemas.str(
                        enum = listOf(
                            "time", "notification", "power", "wifi", "calendar", "geofence",
                            "webhook", "manual",
                        ),
                        description =
                            "What starts it. time: use at, or repeat with hour/minute. notification: package " +
                                "plus optional text. power: plugged plus an optional battery threshold. " +
                                "wifi: ssid plus connected. calendar: leadMinutes before the next timed " +
                                "event whose title contains text. geofence: latitude, longitude, and a " +
                                "radius in metres, firing on arrival or departure. webhook: a POST to the " +
                                "backend's /automations/hooks with this id. manual: only the Run now row or " +
                                "a later call.",
                    ),
                    "at" to Schemas.str(
                        description =
                            "One-time time trigger as RFC3339 with an offset, e.g. " +
                                "2026-11-30T07:00:00+01:00. It must be in the future.",
                        maxLength = 64,
                    ),
                    "repeat" to Schemas.str(
                        enum = listOf("once", "daily", "weekdays", "weekly"),
                        description = "Time trigger repeat. Omit with at for a one-shot; otherwise defaults to daily.",
                    ),
                    "hour" to Schemas.int(minimum = 0, maximum = 23),
                    "minute" to Schemas.int(minimum = 0, maximum = 59),
                    "days" to Schemas.intArray(
                        description = "Weekly trigger days; 1=Sunday … 7=Saturday. Required for weekly.",
                        minimum = 1,
                        maximum = 7,
                    ),
                    "package" to Schemas.str(
                        description = "Notification trigger: the posting app's package name, e.g. com.bank.app.",
                        maxLength = AutomationLimits.PACKAGE_MAX,
                    ),
                    "text" to Schemas.str(
                        description =
                            "Notification trigger: match the title or body. Calendar trigger: match the " +
                                "event title. Ignoring case.",
                        maxLength = AutomationLimits.TEXT_MATCH_MAX,
                    ),
                    "plugged" to Schemas.bool(
                        description = "Power trigger: true when charging starts, false when unplugged. Defaults true.",
                    ),
                    "battery_at_most" to Schemas.int(
                        description = "Power trigger: also require battery at or below this percent.",
                        minimum = 1,
                        maximum = 100,
                    ),
                    "ssid" to Schemas.str(
                        description = "Wi-Fi trigger: the network name. Matching is best effort.",
                        maxLength = AutomationLimits.SSID_MAX,
                    ),
                    "connected" to Schemas.bool(
                        description = "Wi-Fi trigger: true when it connects, false when it disconnects. Defaults true.",
                    ),
                    "leadMinutes" to Schemas.int(
                        description =
                            "Calendar trigger: minutes before the event starts. Defaults " +
                                "${AutomationLimits.CALENDAR_LEAD_DEFAULT}.",
                        minimum = AutomationLimits.CALENDAR_LEAD_MIN.toLong(),
                        maximum = AutomationLimits.CALENDAR_LEAD_MAX.toLong(),
                    ),
                    "latitude" to Schemas.num(
                        description = "Geofence trigger: circle centre latitude.",
                        minimum = AutomationLimits.GEOFENCE_LATITUDE_MIN,
                        maximum = AutomationLimits.GEOFENCE_LATITUDE_MAX,
                    ),
                    "longitude" to Schemas.num(
                        description = "Geofence trigger: circle centre longitude.",
                        minimum = AutomationLimits.GEOFENCE_LONGITUDE_MIN,
                        maximum = AutomationLimits.GEOFENCE_LONGITUDE_MAX,
                    ),
                    "radiusMeters" to Schemas.int(
                        description =
                            "Geofence trigger: radius in metres. Defaults " +
                                "${AutomationLimits.GEOFENCE_RADIUS_DEFAULT}.",
                        minimum = AutomationLimits.GEOFENCE_RADIUS_MIN.toLong(),
                        maximum = AutomationLimits.GEOFENCE_RADIUS_MAX.toLong(),
                    ),
                    "enter" to Schemas.bool(
                        description = "Geofence trigger: true for arrival, false for departure. Defaults true.",
                    ),
                    "label" to Schemas.str(
                        description = "Geofence trigger: optional place name shown on the row.",
                        maxLength = AutomationLimits.GEOFENCE_LABEL_MAX,
                    ),
                    "action" to Schemas.str(
                        enum = listOf("notify", "prompt", "phone"),
                        description =
                            "What it does. notify posts notification_title/notification_body. prompt sends " +
                                "prompt to Jude as one turn (needs the backend). phone runs phone_tool with " +
                                "phone_args, e.g. open_app {\"name\":\"Spotify\"}.",
                    ),
                    "notification_title" to Schemas.str(
                        description = "notify action: notification title.",
                        minLength = 1,
                        maxLength = AutomationLimits.TITLE_MAX,
                    ),
                    "notification_body" to Schemas.str(
                        description = "notify action: notification body.",
                        maxLength = AutomationLimits.NOTIFY_BODY_MAX,
                    ),
                    "prompt" to Schemas.str(
                        description = "prompt action: the words to send to Jude, using this phone's context.",
                        minLength = 1,
                        maxLength = AutomationLimits.PROMPT_MAX,
                    ),
                    "phone_tool" to Schemas.str(
                        description =
                            "phone action: a phone tool id from the catalog, e.g. open_app, set_timer, " +
                                "control_torch. Automation tools, request_confirmation, calls, quick " +
                                "replies, Do Not Disturb, take_photo, and screenshot are not allowed.",
                        maxLength = 64,
                    ),
                    "phone_args" to Schemas.obj(
                        properties = emptyMap(),
                        additional = true,
                    ),
                    "enabled" to Schemas.bool(description = "Start enabled (default true)."),
                ),
                required = listOf("title", "trigger", "action"),
            ),
        ),
        ToolDefinition(
            name = "automation_list",
            description =
                "List the automations on this phone with id, title, enabled, a one-line trigger and action, " +
                    "and last run status. Use it before updating, pausing, or deleting one.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "limit" to Schemas.int(
                        description = "Maximum automations to return (default 50).",
                        minimum = 1,
                        maximum = AutomationLimits.LIST_LIMIT_MAX.toLong(),
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "automation_update",
            description =
                "Edit one automation by id: title, enabled, trigger, or action. Omitted fields keep their " +
                    "value. A supplied trigger or action replaces the whole one and must include every field " +
                    "its kind needs. Time triggers use this phone's local clock.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Automation id."),
                    "title" to Schemas.str(
                        description = "New name.",
                        minLength = 1,
                        maxLength = AutomationLimits.TITLE_MAX,
                    ),
                    "enabled" to Schemas.bool(description = "Pause (false) or resume (true)."),
                    "trigger" to Schemas.str(
                        enum = listOf(
                            "time", "notification", "power", "wifi", "calendar", "geofence",
                            "webhook", "manual",
                        ),
                        description = "New trigger kind; include all its fields.",
                    ),
                    "at" to Schemas.str(
                        description = "One-time time trigger as RFC3339 with an offset.",
                        maxLength = 64,
                    ),
                    "repeat" to Schemas.str(enum = listOf("once", "daily", "weekdays", "weekly")),
                    "hour" to Schemas.int(minimum = 0, maximum = 23),
                    "minute" to Schemas.int(minimum = 0, maximum = 59),
                    "days" to Schemas.intArray(
                        description = "Weekly days; 1=Sunday … 7=Saturday.",
                        minimum = 1,
                        maximum = 7,
                    ),
                    "package" to Schemas.str(
                        description = "Notification trigger package.",
                        maxLength = AutomationLimits.PACKAGE_MAX,
                    ),
                    "text" to Schemas.str(
                        description = "Notification text filter.",
                        maxLength = AutomationLimits.TEXT_MATCH_MAX,
                    ),
                    "plugged" to Schemas.bool(description = "Power trigger: true when charging, false when unplugged."),
                    "battery_at_most" to Schemas.int(
                        description = "Power trigger battery threshold.",
                        minimum = 1,
                        maximum = 100,
                    ),
                    "ssid" to Schemas.str(
                        description = "Wi-Fi trigger network name.",
                        maxLength = AutomationLimits.SSID_MAX,
                    ),
                    "connected" to Schemas.bool(description = "Wi-Fi trigger: connect or disconnect."),
                    "leadMinutes" to Schemas.int(
                        description = "Calendar trigger: minutes before the event starts.",
                        minimum = AutomationLimits.CALENDAR_LEAD_MIN.toLong(),
                        maximum = AutomationLimits.CALENDAR_LEAD_MAX.toLong(),
                    ),
                    "latitude" to Schemas.num(
                        description = "Geofence trigger: circle centre latitude.",
                        minimum = AutomationLimits.GEOFENCE_LATITUDE_MIN,
                        maximum = AutomationLimits.GEOFENCE_LATITUDE_MAX,
                    ),
                    "longitude" to Schemas.num(
                        description = "Geofence trigger: circle centre longitude.",
                        minimum = AutomationLimits.GEOFENCE_LONGITUDE_MIN,
                        maximum = AutomationLimits.GEOFENCE_LONGITUDE_MAX,
                    ),
                    "radiusMeters" to Schemas.int(
                        description = "Geofence trigger: radius in metres.",
                        minimum = AutomationLimits.GEOFENCE_RADIUS_MIN.toLong(),
                        maximum = AutomationLimits.GEOFENCE_RADIUS_MAX.toLong(),
                    ),
                    "enter" to Schemas.bool(
                        description = "Geofence trigger: true for arrival, false for departure.",
                    ),
                    "label" to Schemas.str(
                        description = "Geofence trigger: optional place name.",
                        maxLength = AutomationLimits.GEOFENCE_LABEL_MAX,
                    ),
                    "action" to Schemas.str(enum = listOf("notify", "prompt", "phone")),
                    "notification_title" to Schemas.str(
                        description = "notify action title.",
                        minLength = 1,
                        maxLength = AutomationLimits.TITLE_MAX,
                    ),
                    "notification_body" to Schemas.str(
                        description = "notify action body.",
                        maxLength = AutomationLimits.NOTIFY_BODY_MAX,
                    ),
                    "prompt" to Schemas.str(
                        description = "prompt action text.",
                        minLength = 1,
                        maxLength = AutomationLimits.PROMPT_MAX,
                    ),
                    "phone_tool" to Schemas.str(
                        description = "phone action tool id.",
                        maxLength = 64,
                    ),
                    "phone_args" to Schemas.obj(properties = emptyMap(), additional = true),
                ),
                required = listOf("id"),
            ),
        ),
        ToolDefinition(
            name = "automation_pause",
            description =
                "Pause or resume one automation by id. Paused means the enabled switch is off: nothing " +
                    "fires and no alarm stays armed. This is the same switch the Automations screen shows.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Automation id."),
                    "paused" to Schemas.bool(description = "True to pause, false to resume."),
                ),
                required = listOf("id", "paused"),
            ),
        ),
        ToolDefinition(
            name = "automation_delete",
            description = "Delete one automation by id and cancel its alarm. Its conversation stays.",
            inputSchema = Schemas.obj(
                properties = mapOf("id" to Schemas.int(description = "Automation id.")),
                required = listOf("id"),
            ),
        ),
        ToolDefinition(
            name = "control_torch",
            description = "Turn the phone flashlight on or off.",
            inputSchema = Schemas.obj(
                properties = mapOf("on" to Schemas.bool()),
                required = listOf("on"),
            ),
        ),
        ToolDefinition(
            name = "set_volume",
            description =
                "Set a phone volume stream as a percentage of its maximum. Streams: media, ring, alarm, " +
                    "notification. Reads the level back, so the result reflects the actual level.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "stream" to Schemas.str(enum = listOf("media", "ring", "alarm", "notification")),
                    "percent" to Schemas.int(minimum = 0, maximum = 100),
                ),
                required = listOf("stream", "percent"),
            ),
        ),
        ToolDefinition(
            name = "open_app",
            description =
                "Open an installed app by its visible name, e.g. \"Spotify\", \"YouTube\", \"Settings\". If the name " +
                    "matches several apps the tool returns candidates instead of guessing.",
            inputSchema = Schemas.obj(
                properties = mapOf("name" to Schemas.str(minLength = 1, maxLength = 80)),
                required = listOf("name"),
            ),
        ),
        ToolDefinition(
            name = "open_url",
            description = "Open an http or https URL in the phone browser.",
            inputSchema = Schemas.obj(
                properties = mapOf("url" to Schemas.str(description = "Absolute http(s) URL.")),
                required = listOf("url"),
            ),
        ),
        ToolDefinition(
            name = "take_photo",
            description =
                "Open the phone camera so the user can take a photo. It returns immediately: the " +
                    "tool cannot wait while a person takes a picture. After the shutter is confirmed, Jude " +
                    "stages the photo as an attachment in the conversation composer; the user still has to " +
                    "tap Send. Never claim the photo is sent or that you can see it until the user sends it. " +
                    "Needs Jude open on screen. Nothing is sent automatically.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "screenshot",
            description =
                "Capture one screenshot of the phone screen. Android shows its screen-capture consent " +
                    "dialog; the tool returns immediately with that request pending because it cannot wait " +
                    "for a person. If the user allows it, Jude captures a single frame and stages it as an " +
                    "attachment in the conversation composer; the user still has to tap Send. If the user " +
                    "denies or cancels, nothing is attached. Needs Jude open on screen. Nothing is sent " +
                    "automatically.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "device_status",
            description =
                "Read the phone state: local time, battery, charging, network, volumes, ringer mode, " +
                    "Do Not Disturb, screen state, device model, Android version, Jude version, and locale. " +
                    "Use this before guessing device context.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "location",
            description =
                "Report where the phone is: latitude and longitude, accuracy, fix age, provider, and a " +
                    "street address when reverse geocoding works. Use it only when the user asks where they " +
                    "are or asks for something location-dependent. Needs location permission. If the result " +
                    "says the location or the street address is unavailable, say so and do not guess.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "high_accuracy" to Schemas.bool(
                        description =
                            "Prefer a GPS fix over the network provider. Only for a request that needs " +
                                "precise location (default false).",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "list_reminders",
            description = "List the timers and alarms Jude has scheduled, with ids and trigger times.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "cancel_reminder",
            description =
                "Cancel a timer or alarm by the id returned from set_timer, set_alarm, or list_reminders.",
            inputSchema = Schemas.obj(
                properties = mapOf("id" to Schemas.int(description = "Reminder id.")),
                required = listOf("id"),
            ),
        ),
        ToolDefinition(
            name = "list_notifications",
            description =
                "List currently active phone notifications, newest first, with a key, app, title, and short " +
                    "text. Needs notification access. One-time codes are redacted. Do not read every entry aloud; " +
                    "summarize when the user asks.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = 20,
                        description = "Maximum notifications to return (default 10).",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "read_sms",
            description =
                "Read recent texts, newest first. With SMS access it reads the device SMS inbox; " +
                    "without it, only texts captured from notifications while notification access was on, " +
                    "so older history may be missing. Optional contact filters by sender name or number " +
                    "and query searches the text. It never sends. Stored texts stay on the phone; do not " +
                    "read them aloud verbatim unless the user asks.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "contact" to Schemas.str(
                        minLength = 1,
                        maxLength = 80,
                        description = "Sender name or number to match, ignoring case.",
                    ),
                    "query" to Schemas.str(
                        minLength = 1,
                        maxLength = 100,
                        description = "Keyword to find in the message text, ignoring case.",
                    ),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = 30,
                        description = "Maximum messages to return (default 10).",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "calendar_events",
            description =
                "Read events from the phone's own calendar provider: local calendars and any account " +
                    "the system Calendar app syncs, so it works without the server. Recurring events are " +
                    "expanded. Returns start and end as local ISO-8601 with offset (all-day events use " +
                    "date-only values, with the end date exclusive) plus epoch millis, title, location, " +
                    "calendar name, and organizer/attendee status. Each event carries its provider id, " +
                    "which update_event and delete_event take back. Declined events are hidden unless " +
                    "include_declined is true. Read-only: it never creates or changes events. Use " +
                    "create_event, update_event, or delete_event for the phone calendar; Google Calendar " +
                    "writes stay on the confirmed Google path.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "start" to Schemas.str(
                        description =
                            "Window start as RFC3339, e.g. 2026-02-01T09:00:00+01:00, or epoch millis. " +
                                "Defaults to now.",
                        maxLength = 64,
                    ),
                    "end" to Schemas.str(
                        description =
                            "Window end as RFC3339 or epoch millis. Defaults to 24 hours after start and " +
                                "can be at most 31 days after it.",
                        maxLength = 64,
                    ),
                    "query" to Schemas.str(
                        minLength = 1,
                        maxLength = 100,
                        description = "Keyword to find in the event title or description, ignoring case.",
                    ),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = 50,
                        description = "Maximum events to return (default 20).",
                    ),
                    "include_declined" to Schemas.bool(
                        description = "Include events the user declined. Off by default.",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "create_event",
            description =
                "Add an event to the phone's own calendar: local calendars and any account the system " +
                    "Calendar app syncs, so it works without the server. Use it when the user asks to put " +
                    "something in their phone calendar or to block time. start is RFC3339 with an offset; " +
                    "give end or durationMinutes (default ${CalendarWriteLimits.DURATION_DEFAULT_MINUTES} " +
                    "minutes), and all_day for a date-only event. Attendees with an email become invitees " +
                    "queued for the calendar app, which sends on its next sync; names without an email " +
                    "only go into the description. No confirmation sheet, but it needs Calendar changes " +
                    "access. Returns the new event id, title, and time.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "title" to Schemas.str(
                        description = "Event title, e.g. \"Vet appointment\".",
                        minLength = 1,
                        maxLength = CalendarWriteLimits.TITLE_MAX,
                    ),
                    "start" to Schemas.str(
                        description =
                            "Start as RFC3339 with an offset, e.g. 2026-02-01T09:00:00+01:00, or a date " +
                                "such as 2026-02-01 for an all-day event. Required.",
                        maxLength = 64,
                    ),
                    "end" to Schemas.str(
                        description =
                            "End as RFC3339 with an offset, or a date for an all-day event where it is " +
                                "exclusive. Omit to use durationMinutes.",
                        maxLength = 64,
                    ),
                    "durationMinutes" to Schemas.int(
                        description =
                            "Event length when end is absent (default " +
                                "${CalendarWriteLimits.DURATION_DEFAULT_MINUTES}). Not used for an all-day " +
                                "event: give its end date instead.",
                        minimum = 1,
                        maximum = CalendarWriteLimits.DURATION_MAX_MINUTES.toLong(),
                    ),
                    "location" to Schemas.str(
                        description = "Optional place, e.g. the clinic address.",
                        maxLength = CalendarWriteLimits.LOCATION_MAX,
                    ),
                    "description" to Schemas.str(
                        description = "Optional notes shown in the event.",
                        maxLength = CalendarWriteLimits.DESCRIPTION_MAX,
                    ),
                    "all_day" to Schemas.bool(
                        description =
                            "True for a date-only event such as a birthday. start and end are dates and " +
                                "the end date is exclusive.",
                    ),
                    "calendarId" to Schemas.int(
                        description =
                            "Target calendar id. Omit to use the phone's primary writable calendar.",
                    ),
                    "calendarName" to Schemas.str(
                        description =
                            "Target calendar by display name, as calendar_events showed it, when the id is " +
                                "unknown. Only one calendar may match.",
                        maxLength = CalendarWriteLimits.CALENDAR_NAME_MAX,
                    ),
                    "attendees" to Schemas.str(
                        description =
                            "Optional people. \"Name <email>\" or a bare email becomes an invitee; a " +
                                "name without an email is only recorded in the description.",
                        maxLength = CalendarWriteLimits.ATTENDEES_MAX,
                    ),
                ),
                required = listOf("title", "start"),
            ),
        ),
        ToolDefinition(
            name = "update_event",
            description =
                "Change one event on the phone calendar by the id calendar_events returned. Send only the " +
                    "fields that change: title, start, end, durationMinutes, location, or description. A new " +
                    "start keeps the old length unless end or durationMinutes is also sent. The phone shows " +
                    "an Allow / Cancel sheet before changing anything, so do not call request_confirmation " +
                    "first. This edits the whole event: a repeating series changes for every occurrence. " +
                    "Returns the event id, title, and time.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Event id from calendar_events.", minimum = 1),
                    "title" to Schemas.str(
                        description = "New title when it changes.",
                        minLength = 1,
                        maxLength = CalendarWriteLimits.TITLE_MAX,
                    ),
                    "start" to Schemas.str(
                        description = "New start as RFC3339 with an offset, or a date for an all-day event.",
                        maxLength = 64,
                    ),
                    "end" to Schemas.str(
                        description = "New end as RFC3339 with an offset, or an exclusive date.",
                        maxLength = 64,
                    ),
                    "durationMinutes" to Schemas.int(
                        description = "New length in minutes instead of an end time.",
                        minimum = 1,
                        maximum = CalendarWriteLimits.DURATION_MAX_MINUTES.toLong(),
                    ),
                    "location" to Schemas.str(
                        description = "New place; an empty string clears it.",
                        maxLength = CalendarWriteLimits.LOCATION_MAX,
                    ),
                    "description" to Schemas.str(
                        description = "New notes; an empty string clears them.",
                        maxLength = CalendarWriteLimits.DESCRIPTION_MAX,
                    ),
                ),
                required = listOf("id"),
            ),
            // Destructive: the phone asks before changing an event in the user's calendar.
            confirm = true,
        ),
        ToolDefinition(
            name = "delete_event",
            description =
                "Delete one event on the phone calendar by the id calendar_events returned. The phone shows " +
                    "an Allow / Cancel sheet first. scope all (default) removes a whole repeating series; " +
                    "scope single removes one occurrence and needs instanceStart, the startAt calendar_events " +
                    "gave for it. A whole-event delete is reversible for 24 hours with undo_event_delete; a " +
                    "single occurrence is not. Returns the event id, title, and the undo deadline.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Event id from calendar_events.", minimum = 1),
                    "title" to Schemas.str(
                        description = "Optional event title, shown on the confirmation sheet.",
                        maxLength = CalendarWriteLimits.TITLE_MAX,
                    ),
                    "scope" to Schemas.str(
                        enum = listOf("all", "single"),
                        description =
                            "Which occurrences to remove (default all). single is one occurrence only.",
                    ),
                    "instanceStart" to Schemas.int(description = "Occurrence startAt, epoch millis; single only."),
                ),
                required = listOf("id"),
            ),
            // Destructive: the phone asks before removing an event from the user's calendar.
            confirm = true,
        ),
        ToolDefinition(
            name = "undo_event_delete",
            description =
                "Put back an event deleted by delete_event within the last 24 hours, using the id " +
                    "delete_event returned. The event is re-created on the same calendar with a new id; " +
                    "invitations are not re-sent and attendee rows are not restored. Runs without a " +
                    "confirmation sheet. Fails once the 24-hour window has passed.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "id" to Schemas.int(description = "Event id that delete_event returned.", minimum = 1),
                ),
                required = listOf("id"),
            ),
        ),
        ToolDefinition(
            name = "dismiss_notification",
            description =
                "Dismiss one active, clearable notification by the key from list_notifications. Ongoing " +
                    "notifications and unknown keys are rejected.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "key" to Schemas.str(
                        minLength = 1,
                        maxLength = 500,
                        description = "Key from list_notifications.",
                    ),
                ),
                required = listOf("key"),
            ),
        ),
        ToolDefinition(
            name = "reply_notification",
            description =
                "Send one short reply through a notification's own reply action (RemoteInput), using " +
                    "the key from list_notifications. At most ${ReplyLimits.MAX_TEXT} characters and " +
                    "one reply per call. Only reply when the user asked you to; never invent a reply. " +
                    "During quiet hours, reply only when the user asked in the last turn. Muted apps " +
                    "are refused. Returns the app and key, never the text.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "key" to Schemas.str(
                        minLength = 1,
                        maxLength = ReplyLimits.MAX_KEY,
                        description = "Key from list_notifications.",
                    ),
                    "text" to Schemas.str(
                        minLength = 1,
                        maxLength = ReplyLimits.MAX_TEXT,
                        description = "The reply, in the user's words.",
                    ),
                ),
                required = listOf("key", "text"),
            ),
            // Sending a message always asks for the Allow / Cancel sheet first.
            confirm = true,
        ),
        ToolDefinition(
            name = "media_status",
            description =
                "Report the current media session: app, title, artist, album, whether it is playing, and the " +
                    "transport controls it offers. Returns \"nothing is playing\" when there is no session. Never " +
                    "starts playback.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "media_control",
            description =
                "Control the current media session: play, pause, next, previous, or stop. Needs notification " +
                    "access. Never start playback unless the user explicitly asks; a paused session is the normal " +
                    "case. Returns the action taken and the resulting playing state.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "action" to Schemas.str(enum = listOf("play", "pause", "next", "previous", "stop")),
                ),
                required = listOf("action"),
            ),
        ),
        ToolDefinition(
            name = "set_dnd",
            description =
                "Set the Do Not Disturb mode: off, priority, alarms, or none (total silence). Needs " +
                    "Do Not Disturb access and always asks for confirmation first. Returns the actual mode read " +
                    "back from Android.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "mode" to Schemas.str(enum = listOf("off", "priority", "alarms", "none")),
                ),
                required = listOf("mode"),
            ),
            confirm = true,
        ),
        ToolDefinition(
            name = "search_contacts",
            description =
                "Search the phone address book by name or number. Returns display names with a few phone " +
                    "numbers and email addresses. Needs contacts permission.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(minLength = 1, maxLength = 80),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = 10,
                        description = "Maximum contacts (default 5).",
                    ),
                ),
                required = listOf("query"),
            ),
        ),
        ToolDefinition(
            name = "call_contact",
            description =
                "Place a phone call. Provide a contact name, a number, or both. Resolves exactly one number; " +
                    "if several contacts or numbers match it returns candidates and nothing is dialed. Always " +
                    "asks for confirmation first and needs phone-call permission.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "name" to Schemas.str(minLength = 1, maxLength = 80, description = "Contact name, e.g. \"Anna\"."),
                    "number" to Schemas.str(
                        minLength = 1,
                        maxLength = 40,
                        description = "Phone number as digits or +.",
                    ),
                ),
            ),
            confirm = true,
        ),
        ToolDefinition(
            name = "compose_sms",
            description =
                "Open the SMS app with a recipient and body prefilled. Never sends the message; the user " +
                    "presses send. Needs Jude open on screen. Optional name or number resolves the recipient; an " +
                    "ambiguous name returns candidates.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "name" to Schemas.str(maxLength = 80, description = "Contact name to resolve."),
                    "number" to Schemas.str(
                        maxLength = 40,
                        description = "Phone number; use with or without a name.",
                    ),
                    "body" to Schemas.str(maxLength = 2000, description = "Draft message body."),
                ),
            ),
        ),
        ToolDefinition(
            name = "compose_email",
            description =
                "Open the mail app with recipient, subject, and body prefilled. Never sends the email; the " +
                    "user presses send. Needs Jude open on screen.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "to" to Schemas.str(
                        minLength = 3,
                        maxLength = 254,
                        description = "Recipient email address.",
                    ),
                    "subject" to Schemas.str(maxLength = 200),
                    "body" to Schemas.str(maxLength = 2000),
                ),
                required = listOf("to"),
            ),
        ),
        ToolDefinition(
            name = "open_maps",
            description =
                "Open a map search or place in Google Maps, e.g. a shop, address, or \"coffee near me\". " +
                    "Set navigate to true only when the user explicitly asks to navigate or start " +
                    "directions; that starts turn-by-turn navigation instead of showing a search. " +
                    "Needs Jude open on screen. Jude cannot read the route back.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(
                        minLength = 1,
                        maxLength = 200,
                        description = "Search query or destination address or place name.",
                    ),
                    "navigate" to Schemas.bool(
                        description =
                            "Start navigation to query instead of only opening its search. Only when " +
                                "the user explicitly asks to navigate.",
                    ),
                    "mode" to Schemas.str(
                        enum = listOf("driving", "walking", "cycling", "transit"),
                        description = "Travel mode for navigation (default driving).",
                    ),
                ),
                required = listOf("query"),
            ),
        ),
        ToolDefinition(
            name = "spotify_status",
            description =
                "Report the Spotify integration state: configured (client ID present), authenticated, the " +
                    "active playback device, current track, artist, album, and whether it is playing. Never " +
                    "changes playback or makes sound.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "spotify_search",
            description =
                "Search Spotify for a track, album, artist, or playlist. When Spotify is connected, returns " +
                    "matching names, artists, Spotify URIs, and ids. When it is not configured or not " +
                    "authenticated, opens the installed Spotify app on the search screen and says so, so the " +
                    "user can pick a result. Never starts playback.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(minLength = 1, maxLength = 200),
                    "type" to Schemas.str(enum = listOf("track", "album", "artist", "playlist")),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = 10,
                        description = "Results per type (default 5).",
                    ),
                ),
                required = listOf("query"),
            ),
        ),
        ToolDefinition(
            name = "spotify_play",
            description =
                "Start Spotify playback for a search query or an explicit Spotify URI. Resolves the query " +
                    "to the top matching track, then album, then artist, sends the play command, and reads the " +
                    "player back before reporting success. Requires a connected Spotify account; when Spotify " +
                    "is not configured or not authenticated it returns a clear error and plays nothing. Only " +
                    "use it when the user explicitly asks to play something.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(maxLength = 200, description = "Track, album, or artist to play."),
                    "uri" to Schemas.str(
                        maxLength = 300,
                        description = "Explicit spotify: URI, e.g. spotify:track:…",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "spotify_pause",
            description =
                "Pause the current Spotify playback through the Web API and verify the player state. " +
                    "Requires a connected account and an active device.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "spotify_next",
            description =
                "Skip to the next Spotify track and read the player back to verify the track changed. " +
                    "Requires a connected account and an active device.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "spotify_previous",
            description =
                "Go back to the previous Spotify track and read the player back to verify the track " +
                    "changed. Requires a connected account and an active device.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
        ToolDefinition(
            name = "spotify_open",
            description =
                "Open the Spotify app, or its search screen for a query. Only opens the app; it never " +
                    "starts playback. Needs Jude open on screen.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(maxLength = 200, description = "Optional search to prefill."),
                ),
            ),
        ),
        ToolDefinition(
            name = "request_confirmation",
            description =
                "Ask the user to approve a Google write. Shows an Allow / Cancel sheet on the phone and waits " +
                    "for the answer (about two minutes). Use it before sending mail, changing the calendar, or " +
                    "creating a document. Do not use it before phone_call_contact or phone_set_dnd: those tools " +
                    "show their own sheet automatically. Compose SMS/email tools only draft and never send, so " +
                    "they need no confirmation. Fill fields with one label/value row per critical fact instead " +
                    "of packing everything into message, and set allowLabel to the verb of the write. Proceed " +
                    "only when allowed is true; if it is false, do not perform the action.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "title" to Schemas.str(
                        minLength = ConfirmLimits.TITLE_MIN,
                        maxLength = ConfirmLimits.TITLE_MAX,
                        description = "Short action title, e.g. \"Send the invoice email\".",
                    ),
                    "message" to Schemas.str(
                        maxLength = ConfirmLimits.MESSAGE_MAX,
                        description =
                            "Optional one-sentence summary of what will happen. Use fields for the critical " +
                                "facts instead of packing them into this sentence.",
                    ),
                    "kind" to Schemas.str(
                        maxLength = ConfirmLimits.KIND_MAX,
                        description = "Optional category shown above the title, e.g. \"Email\", \"Calendar\", \"Document\".",
                    ),
                    "fields" to Schemas.strArray(
                        description =
                            "Labelled facts rendered as form rows. Use one row per critical fact: recipient, " +
                                "subject, event title, start time, document title, amount.",
                        maxItems = ConfirmLimits.FIELDS_MAX,
                        items = Schemas.obj(
                            properties = mapOf(
                                "label" to Schemas.str(
                                    minLength = ConfirmLimits.FIELD_LABEL_MIN,
                                    maxLength = ConfirmLimits.FIELD_LABEL_MAX,
                                    description = "Row label, e.g. \"To\", \"Subject\", \"Start\".",
                                ),
                                "value" to Schemas.str(
                                    minLength = ConfirmLimits.FIELD_VALUE_MIN,
                                    maxLength = ConfirmLimits.FIELD_VALUE_MAX,
                                    description = "Row value exactly as the user should see it.",
                                ),
                            ),
                            required = listOf("label", "value"),
                        ),
                    ),
                    "note" to Schemas.str(
                        maxLength = ConfirmLimits.NOTE_MAX,
                        description = "Optional caution shown in small print, e.g. \"This cannot be undone.\"",
                    ),
                    "allowLabel" to Schemas.str(
                        maxLength = ConfirmLimits.ALLOW_LABEL_MAX,
                        description = "Optional button verb, e.g. \"Send\", \"Create\", \"Delete\". Defaults to \"Allow\".",
                    ),
                ),
                required = listOf("title"),
            ),
            // Never confirmed again: this tool is the confirmation.
        ),
    )

    const val instructions: String =
        "These tools act on the user's Android phone. Every call returns a status: only claim " +
            "success when ok is true. Timers, alarms, app launches and URLs are accepted by the system " +
            "rather than verified; volume and device_status are read back. take_photo and screenshot " +
            "return before the person finishes the camera or consent step, so do not claim an image " +
            "was attached or sent until the user confirms it. Automations are stored on the phone: " +
            "call automation_list before saying one exists, and remember that a prompt automation " +
            "needs the backend awake while notification and phone actions do not."
}
