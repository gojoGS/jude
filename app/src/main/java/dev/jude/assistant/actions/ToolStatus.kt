package dev.jude.assistant.actions

/**
 * Maps raw OpenCode tool names to labels a person can understand. Internal coding tools must never
 * leak their identifiers into the status pill, so unrecognized names return null and the caller
 * falls back to the generic "Thinking" status.
 */
internal object ToolStatus {
    fun label(raw: String): String? {
        val name = raw.trim().lowercase()
        if (name.isEmpty()) return null
        return when {
            name.startsWith("phone_spotify_status") -> "Checking Spotify"
            name.startsWith("phone_spotify") -> "Using Spotify"
            name == "phone_call_contact" -> "Making a call"
            name == "phone_compose_sms" -> "Drafting a text"
            name == "phone_read_sms" -> "Checking your texts"
            name == "phone_calendar_events" -> "Checking your calendar"
            name == "phone_compose_email" -> "Drafting an email"
            name == "phone_open_maps" -> "Opening maps"
            name.startsWith("phone_open_") -> "Opening on your phone"
            name == "phone_take_photo" -> "Opening the camera"
            name == "phone_screenshot" -> "Requesting screen capture"
            name == "phone_media_status" -> "Checking media"
            name.startsWith("phone_media_") -> "Controlling media"
            name == "phone_set_timer" -> "Setting a timer"
            name == "phone_set_alarm" -> "Setting an alarm"
            name == "phone_set_volume" -> "Adjusting the volume"
            name == "phone_control_torch" -> "Controlling the torch"
            name == "phone_set_dnd" -> "Updating Do Not Disturb"
            name == "phone_location" -> "Finding your location"
            name.startsWith("phone_list_notifications") ||
                name.startsWith("phone_dismiss_notification") -> "Checking your notifications"
            name.startsWith("phone_list_reminders") ||
                name.startsWith("phone_cancel_reminder") -> "Checking your reminders"
            name.startsWith("phone_search_contacts") -> "Checking your contacts"
            name == "phone_request_confirmation" -> "Waiting for your confirmation"
            name.startsWith("phone_") -> "Checking your phone"
            name.startsWith("google-workspace_") || name.startsWith("google_workspace_") ->
                "Checking Google"
            name.startsWith("feedback_") -> "Filing feedback"
            name.startsWith("websearch") -> "Searching the web"
            else -> null
        }
    }
}
