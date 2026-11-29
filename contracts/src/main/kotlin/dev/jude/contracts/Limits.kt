package dev.jude.contracts

/**
 * Caps for the `request_confirmation` sheet and its transcript chip. The schema the model reads,
 * the phone validation, and the backend snapshot sanitizer all read these values.
 */
object ConfirmLimits {
    const val TITLE_MIN = 1
    const val TITLE_MAX = 80
    const val KIND_MAX = 24
    const val MESSAGE_MAX = 300
    const val NOTE_MAX = 200
    const val ALLOW_LABEL_MAX = 24
    const val FIELDS_MAX = 8
    const val FIELD_LABEL_MIN = 1
    const val FIELD_LABEL_MAX = 24
    const val FIELD_VALUE_MIN = 1
    const val FIELD_VALUE_MAX = 160
}

/**
 * Caps for one `reply_notification` call. A quick reply is one short message through the
 * notification's own RemoteInput action, so both the key and the text are bounded.
 */
object ReplyLimits {
    const val MAX_KEY = 500
    const val MAX_TEXT = 500
}

/**
 * Caps for the phone calendar writes. The tool schemas advertise them, the phone validates the
 * same values, and `ContractLinkTest` pins the phone's copy to this object.
 */
object CalendarWriteLimits {
    const val TITLE_MAX = 200
    const val LOCATION_MAX = 300
    const val DESCRIPTION_MAX = 2000
    const val ATTENDEES_MAX = 500
    const val CALENDAR_NAME_MAX = 120

    /** One event may run at most seven days; an all-day event uses the same cap in whole days. */
    const val DURATION_MAX_MINUTES = 10_080
    const val DURATION_DEFAULT_MINUTES = 60

    /** How long a deleted event can be put back by `undo_event_delete`. */
    const val UNDO_WINDOW_MS = 24L * 60 * 60 * 1000

    /** Snapshots kept for undo; expired and surplus ones are pruned on every delete. */
    const val UNDO_MAX_RECORDS = 10
}

/** Caps for conversation snapshots, shared by the phone store and the backend sanitizer. */
object SnapshotLimits {    /** Newest messages kept per transcript on the phone and accepted from a snapshot. */
    const val MAX_MESSAGES = 200

    /** Backend-side text cap per stored message; the phone does not truncate reply text. */
    const val MAX_MESSAGE_CHARS = 20_000

    /** Phone titles are a single list row, so they stop at 52 characters plus an ellipsis. */
    const val PHONE_TITLE_CHARS = 52

    /** Backend titles come from any client and are only bounded for storage, so they get 200. */
    const val BACKEND_TITLE_CHARS = 200
}

/**
 * Caps for automations. The phone engine enforces them; the tool schemas advertise the same values
 * and `ContractLinkTest` pins the phone's copy to this object.
 */
object AutomationLimits {
    /** One action per firing, and at most this many firings per automation per local day. */
    const val DAILY_CAP = 10

    /** A second firing inside this window is skipped. */
    const val COOLDOWN_MS = 5 * 60_000L

    /** Prompt failures in a row that pause an automation. */
    const val MAX_CONSECUTIVE_FAILURES = 3

    const val TITLE_MAX = 80
    const val NOTIFY_BODY_MAX = 500
    const val PROMPT_MAX = 4000
    const val TEXT_MATCH_MAX = 500
    const val PACKAGE_MAX = 200
    const val SSID_MAX = 64
    const val PHONE_ARGS_MAX = 2000
    const val LIST_LIMIT_MAX = 100

    /** Calendar lead time in minutes: 1 to one day; the default is what the editor pre-fills. */
    const val CALENDAR_LEAD_MIN = 1
    const val CALENDAR_LEAD_MAX = 1440
    const val CALENDAR_LEAD_DEFAULT = 10

    /** Optional payload of one `POST /automations/hooks` call. */
    const val HOOK_TEXT_MAX = 2000

    /** Location fence radius in metres, its editor default, and the optional place name. */
    const val GEOFENCE_RADIUS_MIN = 50
    const val GEOFENCE_RADIUS_MAX = 5000
    const val GEOFENCE_RADIUS_DEFAULT = 200
    const val GEOFENCE_LABEL_MAX = 80
    const val GEOFENCE_LATITUDE_MIN = -90.0
    const val GEOFENCE_LATITUDE_MAX = 90.0
    const val GEOFENCE_LONGITUDE_MIN = -180.0
    const val GEOFENCE_LONGITUDE_MAX = 180.0
}

/** Upload caps shared by the phone and the backend attachment store. */
object AttachmentLimits {
    /** Largest attachment byte count; the phone rejects before Base64-encoding it. */
    const val MAX_BYTES: Long = 8L * 1024 * 1024

    /** Largest Base64 JSON body the backend accepts for one upload. */
    const val MAX_ENCODED_CHARS: Int = 12 * 1024 * 1024
}
