package dev.jude.contracts

/**
 * Live weather from Open-Meteo, which needs no API key. The tool takes either the coordinates from
 * the current turn context ("here") or a named city, and otherwise falls back to the place the
 * service last resolved, so the model never has to guess a location.
 */
object WeatherTools {
    const val DEFAULT_DAYS = 3
    const val MIN_DAYS = 1
    const val MAX_DAYS = 7
    const val MAX_CITY_LENGTH = 100

    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "weather",
            description =
                "Current weather and a $DEFAULT_DAYS-day forecast for a place. For \"here\" or " +
                    "\"outside\", pass the latitude and longitude from the current turn context. When " +
                    "the user names a place, pass city instead, for example \"Budapest\". Never guess " +
                    "coordinates. Returns current conditions, today's hourly rain chance, and daily " +
                    "minimum, maximum, and precipitation for up to $MAX_DAYS days.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "latitude" to Schemas.num(
                        minimum = -90.0,
                        maximum = 90.0,
                        description = "Latitude from the current turn context, for \"here\".",
                    ),
                    "longitude" to Schemas.num(
                        minimum = -180.0,
                        maximum = 180.0,
                        description = "Longitude from the current turn context, for \"here\".",
                    ),
                    "city" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_CITY_LENGTH,
                        description = "Place name, for example \"Budapest\" or \"London, UK\".",
                    ),
                    "days" to Schemas.int(
                        minimum = MIN_DAYS.toLong(),
                        maximum = MAX_DAYS.toLong(),
                        description = "Forecast days, $MIN_DAYS to $MAX_DAYS (default $DEFAULT_DAYS).",
                    ),
                ),
            ),
        ),
    )

    const val instructions: String =
        "The weather tool reports current conditions and a $DEFAULT_DAYS-day outlook from Open-Meteo. " +
            "For \"here\" use the latitude and longitude in the turn context; when the user names a " +
            "place, use city. Omit location on a follow-up and the tool reuses the last place. Do not " +
            "guess a location and do not invent numbers."
}
