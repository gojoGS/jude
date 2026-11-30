package dev.jude.assistant.actions

/**
 * Maps raw OpenCode tool names to labels a person can understand. Internal coding tools must never
 * leak their identifiers into the status pill, so unrecognized names return null and the caller
 * falls back to the generic "Thinking" status.
 *
 * The table is ordered: the first matching predicate wins, so a specific id can sit above the
 * family prefix it belongs to.
 */
internal object ToolStatus {

    private val LABELS: List<Pair<(String) -> Boolean, String>> = listOf(
        { name: String -> name.startsWith("phone_spotify_status") } to "Checking Spotify",
        { name: String -> name.startsWith("phone_spotify") } to "Using Spotify",
        { name: String -> name == "phone_call_contact" } to "Making a call",
        { name: String -> name == "phone_compose_sms" } to "Drafting a text",
        { name: String -> name == "phone_read_sms" } to "Checking your texts",
        { name: String -> name == "phone_calendar_events" } to "Checking your calendar",
        { name: String -> name == "phone_compose_email" } to "Drafting an email",
        { name: String -> name == "phone_open_maps" } to "Opening maps",
        { name: String -> name.startsWith("phone_open_") } to "Opening on your phone",
        { name: String -> name == "phone_take_photo" } to "Opening the camera",
        { name: String -> name == "phone_screenshot" } to "Requesting screen capture",
        { name: String -> name == "phone_media_status" } to "Checking media",
        { name: String -> name.startsWith("phone_media_") } to "Controlling media",
        { name: String -> name == "phone_set_timer" } to "Setting a timer",
        { name: String -> name == "phone_set_alarm" } to "Setting an alarm",
        { name: String -> name == "phone_set_volume" } to "Adjusting the volume",
        { name: String -> name == "phone_control_torch" } to "Controlling the torch",
        { name: String -> name == "phone_set_dnd" } to "Updating Do Not Disturb",
        { name: String -> name == "phone_location" } to "Finding your location",
        {
            name: String ->
            name.startsWith("phone_list_notifications") ||
                name.startsWith("phone_dismiss_notification")
        } to "Checking your notifications",
        {
            name: String ->
            name.startsWith("phone_list_reminders") ||
                name.startsWith("phone_cancel_reminder")
        } to "Checking your reminders",
        { name: String -> name.startsWith("phone_search_contacts") } to "Checking your contacts",
        { name: String -> name == "phone_request_confirmation" } to
            "Waiting for your confirmation",
        { name: String -> name.startsWith("phone_") } to "Checking your phone",
        {
            name: String ->
            name.startsWith("google-workspace_") || name.startsWith("google_workspace_")
        } to "Checking Google",
        { name: String -> name.startsWith("feedback_") } to "Filing feedback",
        { name: String -> name.startsWith("websearch") } to "Searching the web",
    )

    fun label(raw: String): String? {
        val name = raw.trim().lowercase()
        if (name.isEmpty()) return null
        return LABELS.firstOrNull { (matches, _) -> matches(name) }?.second
    }
}
