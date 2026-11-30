package dev.jude.assistant.voice

import java.util.Locale

/**
 * Voice choices for Soniox TTS. Every Soniox voice speaks every supported language, so a single
 * default voice is the norm; per-language overrides only exist for users who want a different
 * speaker for one of the languages Jude listens in.
 */
object VoiceProfile {

    data class Voice(val id: String, val character: String)

    const val DEFAULT_VOICE = "Adrian"
    const val MIN_SPEED = 0.7f
    const val MAX_SPEED = 1.3f

    /** Voices offered by `tts-rt-v2`, with a short character note for the picker. */
    val VOICES: List<Voice> = listOf(
        Voice("Maya", "Warm, steady female"),
        Voice("Daniel", "Polished male"),
        Voice("Noah", "Lively young male"),
        Voice("Nina", "Bright, expressive female"),
        Voice("Emma", "Smooth, relaxed female"),
        Voice("Jack", "Friendly male"),
        Voice("Adrian", "Deep, authoritative male"),
        Voice("Claire", "Articulate female"),
        Voice("Grace", "Soothing female"),
        Voice("Owen", "Grounded male"),
        Voice("Mina", "Soft, thoughtful female"),
        Voice("Kenji", "Calm, precise male"),
        Voice("Rafael", "Spanish-accented male"),
        Voice("Mateo", "Youthful Spanish male"),
        Voice("Lucia", "Mature Spanish female"),
        Voice("Sofia", "Bright Spanish female"),
        Voice("Oliver", "Calm British male"),
        Voice("Arthur", "Deep British male"),
        Voice("Isla", "Lively British female"),
        Voice("Victoria", "Refined British female"),
        Voice("Cooper", "Bold Australian male"),
        Voice("Mason", "Relaxed Australian male"),
        Voice("Ruby", "Confident Australian female"),
        Voice("Elise", "Warm Australian female"),
        Voice("Arjun", "Deep Indian male"),
        Voice("Rohan", "Lively Indian male"),
        Voice("Priya", "Clear Indian female"),
        Voice("Meera", "Polished Indian female"),
    )

    fun known(id: String): Boolean = VOICES.any { it.id == id }

    fun character(id: String): String =
        VOICES.firstOrNull { it.id == id }?.character ?: "Custom voice"

    /**
     * [language] is the Soniox LID code, e.g. "en" or "hu"; a region suffix is ignored. An empty or
     * unknown override falls back to [defaultVoice], and a blank default falls back to Adrian.
     */
    fun resolveVoice(
        defaultVoice: String,
        overrides: Map<String, String>,
        language: String,
    ): String {
        val code = language.trim().lowercase().substringBefore('-')
        val override = overrides[code]?.trim().orEmpty()
        if (override.isNotEmpty()) return override
        return defaultVoice.trim().ifEmpty { DEFAULT_VOICE }
    }

    fun clampSpeed(value: Float): Float {
        if (!value.isFinite()) return 1f
        return value.coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /** "1.00×" stays compact in a settings subtitle. */
    fun speedLabel(value: Float): String =
        String.format(Locale.getDefault(), "%.2f×", clampSpeed(value))
}
