# Jude roadmap (revised 2026-11-21)

Scope change: **wake word and always-on listening are deferred.** Building a usable, reliable
assistant first; hands-free activation only after the rest works. See ADR 0003.

## Product target for "v1 usable"

A phone app that:

- opens fast, one tap to talk (push-to-talk), clear conversation UI;
- transcribes English and Hungarian speech reliably, with sensible end-of-utterance;
- speaks answers (English + Hungarian) with controllable interruption;
- keeps conversation context through OpenCode sessions;
- performs real actions: Spotify, Google Calendar/Gmail/Contacts/Drive, Android intents;
- reports what actually happened, asks when ambiguous, confirms sensitive actions;
- works over Tailscale against OpenCode `serve` on the laptop, with retries and visible errors.

## Phases

### Phase 1 — Usable voice client (no agent yet) — in progress
- App shell: conversation screen, mic button, transcript, playback controls.
- `SttEngine` interface; implementation: **Soniox real-time STT** (`stt-rt-v6`, WebSocket,
  PCM s16le 16 kHz, `language_hints: [en, hu]`, endpoint detection, manual finalize on release).
- `TtsEngine` interface; implementation: **Soniox real-time TTS** (`tts-rt-v2`, WebSocket,
  streaming PCM to `AudioTrack`, en/hu voice, cancel support).
- `TokenProvider` with a debug-only static key provider (key never committed); backend-minted
  temporary keys arrive in Phase 2.
- Backend abstraction: a fake echo/configurable HTTP endpoint so the app is usable without OpenCode.
- Exit criteria: on-device conversation loop (speak → text → reply → speak) in both languages,
  measured Soniox latency and transcription accuracy on a small fixed phrase set.

Done so far: `ConversationActivity` (tap-to-talk, transcript, stop voice), `SonioxSttEngine`,
`SonioxTtsEngine` and speaker loopback tests in English and Hungarian. Soniox language
identification selects the TTS voice, and the app sends the same language code with the turn so the
backend pins the reply language for that message. (The Phase 1 placeholder agent and the static
debug key were replaced by the Phase 2 backend.)

### Phase 2 — OpenCode backend + Soniox credentials — done (2026-11-21)
- `opencode serve` on the laptop, spawned and authenticated by `server/jude-backend.mjs`; Tailscale
  or LAN reachable, bearer-token protected.
- Session create/resume, prompt send, streamed text deltas, interrupt, and error handling.
- Token endpoint mints single-use Soniox keys (`transcribe_websocket` / `tts_rt`) so no long-lived
  key ships with the app.
- Streamed agent text is spoken sentence by sentence; **Stop voice** interrupts both playback and
  the agent turn.
- Exit criteria met: voice round-trip through OpenCode with context preserved across turns, and no
  long-lived Soniox key on the device. See ADR 0005.
- Follow-ups: `/message` fallback when the event stream reconnects mid-turn; HTTPS instead of
  cleartext; a proper `jude` tool set (Phase 4) and device-side action bridge.

### Phase 2b — Product UI — done (2026-11-21)
- Replaced the test harness with a product surface: animated orb, chat transcript, streaming
  assistant bubbles, status pill, bottom-sheet actions, voice-first copy.
- Diagnostics and audio tests moved behind the overflow menu; the launcher icon, theme, typography
  (Poppins), palette, and motion are defined in `docs/ui.md`.
- Orb reacts to microphone level while listening and switches to a rotating arc while thinking.
- Design rule: new capabilities must fit this grammar (screen/sheet/inline control), not add debug
  buttons to the conversation surface.

### Phase 2c - Conversation controls - done (2026-11-22)
- Settings is a hub: **Voice & input**, **Integrations**, **Action permissions**, **History**, and
  **About**. Each section is its own screen with one row grammar (`SettingsViews`).
- Spoken replies are optional (default on). Off means replies stream into the transcript with no
  TTS key fetch and no Speaking state; developer voice tests still speak.
- Auto-send after a pause is opt-in (default off = tap-to-send). When on, Soniox's `<end>` ends the
  turn once there is finalized text; a pause before speech keeps the mic open.
- Text composer under the orb: type and send, or tap the mic inside the field to dictate into it.
  Dictation never sends; voice turns and dictation cannot overlap. The composer rides above the IME.
- Verified on-device: hub and all sub-screens, readback on/off (logcat shows SonioxTts only when
  on), typed send, dictation start/stop, keyboard insets, and the Settings hub summaries.
- Voice capture starts on the orb tap with a 1.5 s pre-roll, so speech during the key fetch and
  WebSocket handshake is kept. Silero VAD gates the session (default on, 15 s no-speech timeout):
  a silent tap never fetches an STT key or opens Soniox. Gate off streams immediately; dictation
  always streams. Verified: silent tap made no Soniox connection; a loopback phrase opened the gate,
  connected, and transcribed from the first word.
- Conversation shell: slim header with burger (conversation list) and gear (Settings); no title or
  dot. Orb is the only bottom control by default; swipe up swaps it for the composer and back.
  Swipe left starts a new conversation, swipe right opens the list. Mode switches are idle-only.
- Conversations and text transcripts persist locally (`ConversationStore`, caps 50 threads and 200
  messages each). Titles come from the first user message; the list shows active state, counts, and
  timestamps; selecting a thread restores it and resumes its backend session. New threads get new
  ids and never reset old sessions.

### Phase 3 - Spotify - done and verified (2026-11-22)
- Auth: Authorization Code + PKCE (`jude://spotify-callback`), Keystore-encrypted tokens,
  refresh-on-expiry and one refresh on 401. No client secret.
- Web API only (App Remote SDK not needed): search → explicit top track/album/artist → playback →
  `/v1/me/player` read-back. Transport tools verify where practical.
- No-auth fallback: search and open launch the installed Spotify app; playback tools return a clear
  error. `media_control` is unchanged.
- Exit: "play <artist>'s latest album" works and is verified, not guessed. **Done:** client ID
  configured, account connected, and verified on-device with media volume at 0: status, pause
  (idempotent), play by query, album playback plus next, and a full agent turn. One 403 during the
  run was misreported as a Premium error; the mapping now checks Spotify's `PREMIUM_REQUIRED`
  reason, so only genuine Premium restrictions get that message.

### Phase 4 — Action framework
- Device action bridge: phone opens `/device/stream` to the backend, backend exposes `phone_*`
  tools over MCP to the `jude` agent, results come back through `/device/result`. No inbound port
  on the phone; the existing bearer token authenticates both directions.
- Structured tool schemas, resolution step, confirmation policy, result verification, execution
  history. Reused by every later integration.
- Phase 4a (no permissions): timers, alarms, torch, volume, open app/URL, device status.
  **Done (2026-11-21):** MCP server `server/mcp.mjs`, phone SSE bridge, `DeviceActions` with nine
  tools. The bridge runs in a `specialUse` foreground service (screen-off, boot restart), timers and
  alarms are Jude-owned `AlarmManager` reminders, and **More → Settings → Action permissions** controls the master
  switch, per-tool switches, background bridge, and blocked apps. Verified volume/torch/app-launch/
  status and reminders end to end, including screen-off actions, the settings UI, and a real reboot
  (bridge restarted, repeating alarm survived and was cancelled).
- Phase 4b (2026-11-22): notification listener (list/dismiss, media transport, DND status/change),
  contact lookup, confirmed calls, SMS/email compose, and maps. **Done and verified:** notification
  access, media read/control with no playback during tests, DND status, contact search, SMS/email
  composers, maps, call confirmation Cancel path, and the ACCESS rows in **Settings - Action
  permissions**. Calls and
  DND use the app's own confirmation sheet; compose tools never send.
- Capability matrix, limits, and safety classes: `docs/actions.md`.

### Phase 5 — Google services
- Calendar → Gmail → Contacts → Drive, via official APIs/OAuth; reuse existing
  `workspace-mcp` where it fits.
  **Read-only pass done (2026-11-21):** the `jude` agent reuses the laptop's `workspace-mcp`
  through OpenCode, with calendar, contacts, Gmail, Tasks, Drive, Docs, Sheets, Slides, and Forms
  reads allowed. Verified calendar and contact queries through `/chat`. The backend waits for MCP
  catalogs before the first prompt, and `/health` reports `tools`.
  **Confirmed writes done (2026-11-22):** Gmail send, calendar create/update/delete, and Docs
  create, each behind `phone_request_confirmation`. All other Google writes stay denied. Verified
  cancel/allow, one self-send, a create→read-back→delete calendar cycle, and Doc creation. See
  `docs/actions.md` and ADR 0008.

### Phase 6 — Android system integrations
- App launch, battery/device info, volume, alarms/timers, notifications, location, intents.
- Only capabilities available to a normal app (no privileged shortcuts).
- Most of this is Phase 4's device action surface; Phase 6 adds the settings/permission UX and the
  wider intent catalog (share, maps, SMS/email compose, calendar insert).

### Phase 7 — Hands-free (deferred)
- Revisit wake word (microWakeWord primary, openWakeWord fallback), default-assistant role,
  `VoiceInteractionService`, assist-key/gesture launch, screen-off behaviour, battery budget.
- Spike A already proved the assistant role and background mic work on the target device;
  that code is kept as evidence, not shipped.
- Only starts after Phases 1–6 meet their exit criteria.

### Phase 8 — Refinement
- Context quality, interruption/barge-in, streaming speech, proactive/alarms, diagnostics.

## Explicit non-goals for now

- No always-on microphone, no hotword service, no wake-word engine bundling.
- No reliance on being the default assistant for core functionality.
- No UI polish beyond what makes conversation and actions usable.

## Unknowns to resolve early

1. Soniox Hungarian accuracy on this device's mic and typical far-field conditions; English/Hungarian
   code-switching quality.
2. Soniox end-to-end latency (last word → final token → agent → first audio) and behaviour on
   mobile data vs Wi-Fi.
3. TTS voice choice and prosody for Hungarian; barge-in/cancellation feel.
4. OpenCode `serve` API shape for sessions/streaming (Spike B).
5. Secure handling of Soniox temporary keys from the phone to the laptop endpoint.
