# ADR 0004: Soniox for speech-to-text and text-to-speech

- Status: accepted
- Date: 2026-11-21
- Context: `docs/roadmap.md`, ADR 0003

## Decision

Use **Soniox** for both directions:

| Direction | API | Model | Transport |
| --- | --- | --- | --- |
| STT | Real-time transcription | `stt-rt-v6` | WebSocket `/transcribe-websocket` |
| TTS | Real-time generation | `tts-rt-v2` | WebSocket `/tts-websocket` |

Hungarian is in Soniox's supported language list for both STT and TTS (`hu`), alongside English (`en`).
One unified model handles language mixing, which fits an English/Hungarian assistant.

### STT configuration

- `language_hints: ["en", "hu"]`, `enable_language_identification: true` so tokens carry a language.
- `enable_endpoint_detection: true` — the model finalizes tokens when the speaker stops; this is our
  end-of-utterance signal instead of a hand-rolled silence timer.
- `audio_format: "pcm_s16le"`, `sample_rate: 16000`, `num_channels: 1` fed from `AudioRecord`.
- `context` terms for domain vocabulary: "Jude", "OpenCode", Spotify/Google product names, user's
  calendar/contact names as they become known.
- UI: final tokens append to the transcript, non-final tokens render provisionally and are replaced.
- Manual `{"type":"finalize"}` on push-to-talk release so a short press still yields text.

### TTS configuration

- `model: "tts-rt-v2"`, `language: "en"` or `"hu"`, chosen voice, `audio_format: "pcm_s16le"`,
  `sample_rate: 24000`.
- Text is sent as chunks while the agent streams, so speech starts before the full answer exists.
- Audio chunks are decoded and written to a streaming `AudioTrack`.
- Cancellation stops playback and terminates the stream; no half-sentence kept playing.
- No `TextToSpeech` platform dependency in the product path. Platform TTS stays only as an optional
  fallback and for the Phase 0 spike code.

### Credentials

The long-lived Soniox API key must never ship in the APK. Soniox's own guidance: server key stays on a
backend, clients use **temporary API keys**.

- `TokenProvider` interface in the app.
- `DevStaticKeyProvider` (debug builds only): key injected from a Gradle property in
  `local.properties`/environment, never committed, with a startup warning.
- `BackendKeyProvider` (Phase 2): calls a small endpoint on `bz-laptop` that mints temporary keys with
  `usage_type` `transcribe_websocket` or `tts_rt`, `single_use: true`,
  `expires_in_seconds: 60`, `max_session_duration_seconds` bounded per service, and a
  `client_reference_id` for usage logs.
- Release builds must refuse to run without the backend provider.

## Consequences

- Voice now requires network connectivity. No offline STT/TTS in v1; the platform recognizer/TTS
  remain possible degraded-mode fallbacks later.
- Cost is predictable but non-zero: roughly $0.12/h streaming STT and $0.70/h generated TTS.
- Audio and transcripts leave the device and are processed by Soniox; EU data residency endpoints are
  available if needed. This must be stated in the app and README.
- One extra backend endpoint is required earlier than planned (Phase 2 instead of later). It stays a
  single small service, not a microservice fleet.
- Hungarian quality is now the vendor's claim, not ours; Phase 1 must measure it with a fixed phrase
  set in both languages.
- No official Soniox Android SDK, so the app owns an OkHttp WebSocket client for both APIs, including
  reconnect/keepalive handling (`ping`/keepalive messages, stream reconnect rules).
