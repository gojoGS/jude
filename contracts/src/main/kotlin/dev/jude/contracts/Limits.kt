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

/** Caps for conversation snapshots, shared by the phone store and the backend sanitizer. */
object SnapshotLimits {
    /** Newest messages kept per transcript on the phone and accepted from a snapshot. */
    const val MAX_MESSAGES = 200

    /** Backend-side text cap per stored message; the phone does not truncate reply text. */
    const val MAX_MESSAGE_CHARS = 20_000

    /** Phone titles are a single list row, so they stop at 52 characters plus an ellipsis. */
    const val PHONE_TITLE_CHARS = 52

    /** Backend titles come from any client and are only bounded for storage, so they get 200. */
    const val BACKEND_TITLE_CHARS = 200
}
