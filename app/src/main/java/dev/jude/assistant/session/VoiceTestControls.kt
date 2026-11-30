package dev.jude.assistant.session

/** Developer voice-test entry points, delegated so the session facade stays the composition root. */
internal interface VoiceTestControls {
    fun setSpeechLanguage(language: String)
    fun speak(text: String, language: String, explicit: Boolean)
    fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit)
    fun settleReply()
}

/** Speaks and settles without owning any conversation state. */
internal class VoiceTestControlsImpl : VoiceTestControls {

    private lateinit var speech: () -> SpeechPort
    private lateinit var reply: () -> ReplyPort

    fun bind(speech: () -> SpeechPort, reply: () -> ReplyPort) {
        this.speech = speech
        this.reply = reply
    }

    override fun setSpeechLanguage(language: String) {
        speech().replyLanguage = language
    }

    override fun speak(text: String, language: String, explicit: Boolean) =
        speech().enqueue(text, language, explicit)

    override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) =
        speech().playPhrase(text, language, onFailure)

    override fun settleReply() = reply().settle()
}
