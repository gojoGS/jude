# Phase 0 feasibility report

Status: Phase 0 complete; Phase 1 (Soniox voice loop) working on-device.
Last updated: 2026-11-21.

## Answers so far

### Q1. Can a third-party app be the digital assistant on Android 15 / HyperOS 2?

**Yes, proven on the target device** (Redmi 12, Android 15 / API 35, HyperOS `OS2.0.211.0.VHZEUXM`).

Evidence from Spike A (`app/`, package `dev.jude.assistant`):

| Observation | Result |
| --- | --- |
| `VoiceInteractionService` declared + registered | Recognized by `cmd package query-services`; device already had 4 third-party assistants (Google, Perplexity, Claude, ChatGPT) |
| Setting as default via `settings put secure voice_interaction_service` | Framework binds it: `dumpsys voiceinteraction` → `mComponent=dev.jude.assistant/.JudeVoiceInteractionService`, `Session service=dev.jude.assistant.JudeSessionService` |
| Session displayed on `KEYCODE_ASSIST` (219) | Yes: `VISS.onNewSession` → `VISession.onCreate` → `onCreateContentView` → `onShow flags=0x7` |
| Session draws its own UI | Yes, custom view visible over the previous app |
| TTS from the session | Yes, `TextToSpeech` init `SUCCESS`, utterance spoken |
| Microphone inside the session | Yes, `AudioRecord` 16 kHz, 5 s, peak amplitude 22843 |

Hard requirements discovered:

- `android.voice_interaction` meta-data is mandatory and the referenced XML **must** declare both
  `sessionService` and `recognitionService`. Without `recognitionService` the manager reports
  `NOT VALID: No recognitionService specified` and never binds the service. A stub
  `RecognitionService` is enough to be valid.
- The session service needs `BIND_VOICE_INTERACTION` + the `VoiceInteractionSessionService` filter.
- On API 36 SDK, `VoiceInteractionSession.onCreateContentView()` takes **no arguments** (the old
  `(inflater, container)` overload is gone), and `VoiceInteractionService.onGetSupportedVoiceActions`
  now returns `Set<String>` instead of `int`.

Not yet tested: selection through the stock Settings UI (we used the secure setting), keyguard
invocation (`supportsLaunchVoiceAssistFromKeyguard`), behaviour after reboot, `VoiceInteractionSession`
audio-focus handling against other assistants.

### Q2. Is continuous / background microphone access practical without root?

**Yes, for a foreground service.** Observed on Android 15:

| Scenario | Result |
| --- | --- |
| FGS `foregroundServiceType=microphone`, started while app visible | Starts, records (`MicProbe.startForeground ok`, appop `RECORD_AUDIO` allowed) |
| App moved to background (Home) | Recording continues, `isForeground=true types=0x00000080` |
| Screen off / dozing (`mWakefulness=Dozing`) | Recording continues, 2-second level reports for 15 s+ |
| 60 s continuous capture at 16 kHz | Stable, no dropouts |

Still open for Phase 0: starting the microphone FGS **from the background** without a user action
(Android 14+ restriction), restart after process death / reboot, HyperOS battery-kill behaviour over
hours, and whether hotword detection actually stays alive under Doze.

### Q3. Wake word / STT engine choice

Evaluated in `docs/spikes/wake-word.md`; decision in `docs/adr/0002-wake-word-engine.md`.

- Public Android SDK exposes **no** hotword-detection API (`createHotwordDetector`,
  `AlwaysOnHotwordDetector`, `HotwordDetectionService` are `@SystemApi`), so DSP/OEM hotword is not
  available to a third-party app even as default assistant. Wake word must be in-app software.
- Chosen: **microWakeWord** primary (Apache-2.0, TFLite-micro/JNI, lowest CPU, already shipped in
  Home Assistant Android #6312 and `brownard/Ava`), **openWakeWord** fallback (Apache-2.0 code,
  ONNX Runtime, easiest custom training), **sherpa-onnx KWS** benchmark (Apache-2.0, also future
  VAD/ASR runtime). Porcupine is a measurement baseline only.
- Confirmed by prior art: the OS blocks third-party DSP hotword (`@SystemApi`), background listening
  requires the default-assistant role, and the real risks are battery and pocket-distance accuracy.
- Default phrase: "Hey Jude"; "Hey OpenCode" is phonetically awkward for synthetic training.
- **Deferred** per ADR 0003: wake word and always-on listening are out of v1 scope; measurement work
  starts only in Phase 7.

### Q4. OpenCode server API

Tested and solved in Phase 2: session create/resume, prompt, streamed deltas, interrupt, and the
event stream are all driven by the JVM backend in `backend/` (ADR 0005). Tool calls are the next open
question; the proposed MCP + device bridge is in `docs/actions.md`.

### Q5 / Q6. Spotify and Google

Not yet tested. Spotify Premium confirmed; Google reuses GCP `optimum-vine-338111` (desktop OAuth
client exists, Android client still required).

## Device / tooling constraints worth remembering

- HyperOS blocks `adb install` with `INSTALL_FAILED_USER_RESTRICTED` until **Install via USB** is
  enabled in Developer options. Expect the same after every OS update.
- Wireless debugging port changes per session; re-pair if `adb connect` refuses.
- No Android Studio, no emulator used: Gradle 9.9.2 + AGP 9.5.2 (built-in Kotlin) + JDK 21 +
  SDK 36 is the whole toolchain.
- Building against SDK 36 while the device runs 35 is fine; keep `minSdk=35`, `targetSdk=35`.

## Phase 1 — Soniox voice loop (redmi 12, Wi-Fi + Tailscale path)

Verified end-to-end with the app's own speaker loopback (TTS plays a phrase while STT records it, so
one device exercises both directions):

| Check | Result |
| --- | --- |
| STT WebSocket connect (`stt-rt-v6`) | ~0.8 s to `101 Switching Protocols` |
| STT English loopback | "Hello, Jude. This is a microphone and speech test." → exact transcript |
| STT Hungarian loopback | "Szia Jude, ez egy mikrofon és beszédteszt." → `Szia, Jude, ez egy mikrofon és beszédteszt.` (LID `hu`) |
| End-of-utterance | `<end>` token arrives ~2–2.5 s after speech stops with the current endpoint settings |
| TTS WebSocket connect (`tts-rt-v2`) | ~0.5 s to first PCM chunk |
| TTS audio | 12 chunks / 152 KB PCM16 24 kHz ≈ 3.2 s speech for a 46-char sentence; smooth playback |
| TTS Hungarian | `lang=hu`, same voice, natural prosody |
| Language handling | Soniox token `language` field (majority vote) drives reply and TTS language |

Implementation lessons (all fixed):

- OkHttp 5.5.x requires `compileSdk 37`; pinned `okhttp 4.12.0` until compileSdk moves.
- `AudioTrack` with `USAGE_ASSISTANT` was silent on HyperOS; `USAGE_MEDIA` + `CONTENT_TYPE_SPEECH`
  plays. Volume key changes confirmed the stream.
- **Playback was truncated mid-sentence.** Two causes: (a) all socket callbacks pushed their
  end-of-audio sentinel into one shared queue, so a previous stream's `onClosed` ended the *next*
  utterance immediately; (b) the writer released the `AudioTrack` as soon as the last network chunk
  arrived, discarding several seconds still buffered. Each utterance now owns its socket + queue, and
  playback polls `playbackHeadPosition` until every written frame has played before releasing
  (`played head=284672 frames=284672` on an 11.9 s clip).
- Soniox emits control tokens `<end>` (endpoint) and `<fin>` (finalized); they must be filtered, or
  `<fin>` leaks into the transcript as text (`segment: <fin>`) and triggers a bogus reply.
- The recorder kept running after a segment and transcribed its own TTS echo; STT is cancelled as
  soon as a segment is delivered.
- Concurrent STT streams were possible from double taps; `start()` is now idempotent.
- Tapping **Talk** during playback cancels synthesis and starts listening (verified: `stop` then
  `connecting` in the same second).

Known gaps: loopback echo means real push-to-talk needs half-duplex audio (mic muted or AEC while
speaking); no VAD/barge-in by voice (barge-in is by tap); no retry/backoff on socket failure;
accuracy not yet measured on a fixed phrase set.

## Phase 2 — OpenCode backend + Soniox credentials

Implemented in the JVM backend (`backend/`); design and trade-offs in ADR 0005.

| Check | Result |
| --- | --- |
| Backend health | `{"ok":true,"opencode":true,"events":true}` with the child server and SSE stream up |
| Soniox temporary key | `POST /soniox/key` returns `snx_temp_…`, single-use, 60 s expiry |
| Voice turn (en) | "Hello Jude, this is a microphone and speech test." -> agent reply split into 3 sentences, all played |
| Voice turn (hu) | "Szia, Jude, ez egy mikrofon és beszédteszt." -> Hungarian reply, `lang=hu` for every TTS chunk |
| Conversational persona | dedicated `jude` agent: 1–3 short spoken sentences, no markdown, no repo talk |
| Context across turns | same OpenCode session reused; a follow-up recalled the previous instruction |
| Latency (segment -> first audio) | ~2.9 s on LAN with the default model; TTS chunk starts ~0.5 s after its socket opens |
| Sentence gaps | ~10 ms between sentences when the next key is prefetched |
| Stop voice | cancels playback and `POST /chat/cancel` interrupts the agent turn |
| Key handling | APK contains no long-lived Soniox key; every STT/TTS stream gets a fresh single-use key |

Issues found and handled:

- OpenCode requires Basic auth (`opencode:<password printed by serve>`), not bearer.
- Session create returns `{data:{id}}`; the bare `id` field is the envelope's.
- Endpoint detection (`<end>`) must be ignored for push-to-talk: the turn ends when the user taps
  stop, otherwise the agent replies mid-sentence. `<fin>` (manual finalize) delivers the segment.
- The first attempt let the agent answer as a coding agent with repo context; fixed by running the
  child in `server/workspace` with a `jude` agent and denying all tools until Phase 4.
- The final SSE frame was dropped because the turn was marked closed before writing it.
- `CLEARTEXT` was blocked until `usesCleartextTraffic` was enabled in the manifest.
- The phone's Tailscale was offline during testing, so LAN was used; a firewall rule for TCP 8787
  was added for when Tailscale returns.

## Known gaps

- Playback and recognition tests are hidden in the developer menu; they are not part of the product
  flow.
- The transcript is not persisted: leaving the process loses the visible history even though the
  agent session keeps context.
- No message actions (copy, replay), no settings screen, no keyboard input fallback yet.
- Diagnostics screens (`MainActivity`) still use the old minimal layout.

## Next spikes

Priority changed by ADR 0003: voice in/out and backend integration first, hands-free later.

1. Device-side action bridge: Android intents and app control exposed to the agent as tools (Phase 4).
2. Spotify OAuth + App Remote playback with verified state (Phase 3).
3. Google Calendar/Gmail/Contacts/Drive through the existing workspace MCP (Phase 5).
4. Harden the backend: `/message` fallback after event-stream reconnects, HTTPS, service supervision.
5. Deferred to Phase 7: wake word, assistant role, background microphone, Doze/HyperOS kill behaviour.
