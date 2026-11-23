package dev.jude.contracts

import kotlinx.serialization.json.Json

/**
 * Wire format shared by the phone and the backend. Both sides must use the same instance so
 * field naming, defaults, and unknown-field tolerance stay identical.
 */
val JudeJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
    isLenient = false
}
