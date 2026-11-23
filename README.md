# Jude

Open, extensible Android voice assistant with OpenCode as the agent runtime.
See `INIT.md` for the full specification and `docs/` for Phase 0 findings.

## Current state

Phase 2 works end-to-end on-device: tap the orb, Soniox real-time STT (short-lived key), the Jude
backend on the laptop forwards the transcript to an OpenCode session with a voice-shaped `jude`
agent, and the streamed answer is spoken sentence by sentence with Soniox TTS. Verified in English
and Hungarian, including agent context across turns. **Speak replies** under
**More → Settings → Voice & input** turns readback off for text-only answers; it is on by default.

**Send after a pause** in the same screen is off by default: you tap the orb to send. Enable it and
Jude sends the turn when Soniox reports an endpoint pause after speech; a pause before you say
anything keeps the mic open.

**Wait for speech** (also under Voice & input, on by default) is the local Silero VAD gate: the orb
tap starts microphone capture immediately, which is buffered as a ~5 s pre-roll, and the Soniox
key fetch and socket open only after speech is confirmed. The orb shows an armed state with mic-driven
rings while the turn is still local; the "Connecting" pill appears only once the key fetch starts. The
pre-roll is flushed as soon as the socket opens, so the first words are not lost to connection latency,
and a failed key fetch is retried once. A silent tap never contacts Soniox and returns to idle after a
15 s no-speech timeout. Turning the gate off fetches the key and streams immediately; the pre-roll
still covers the handshake. Dictation always uses the pre-roll and never waits for the gate.

The conversation screen probes `/health` every 15 s. When the laptop is unreachable the idle hint
says "Laptop offline · tap to type" and an orb tap explains the offline state instead of recording
speech that cannot be transcribed; a recovered probe restores the normal hint.

The UI is a product surface (see `docs/ui.md`): animated orb, chat bubbles, streaming replies,
status pill, bottom-sheet actions. Diagnostics and audio test tools live behind the overflow menu.

A composer under the orb takes typed messages and dictation. Type and tap send: the field clears,
the message appears as a normal user bubble, and the reply streams as usual. The mic inside the field
dictates into the composer instead of starting a voice turn: partial text fills the box after
anything already typed, tapping it again finalizes the transcript, and dictation never sends, even
with **Send after a pause** on. Typed turns pick the TTS voice from the phone's locale (English or
Hungarian; anything else falls back to English). Every turn also sends that language to the backend,
which pins the reply language in the prompt, so an English message gets an English answer even when
earlier turns or tool results are Hungarian.

Both bottom-bar plus buttons attach a file to the next turn. The picker accepts images, PDFs, text,
and JSON up to 8 MB; the chosen file appears in a removable chip and is sent with the next typed or
spoken message. Files go inline to OpenCode as a data URL (text, PNG/JPEG/GIF/WebP, and PDF are
model-visible), so neither the phone nor the backend stores an uploaded copy.

Phase 4a (device actions, see `docs/actions.md`) adds real phone actions: the `jude` agent calls
`phone_*` tools over a loopback MCP server, the backend pushes the call to the app over SSE, the
app executes it and returns the result. Timers, alarms, flashlight, volume, opening apps/URLs, and
device status work without any new permission. The bridge runs in a foreground service, so it keeps
working with the screen off; Jude-owned reminders also survive a reboot.

Phase 4b adds the notification listener and the first runtime permissions: active notifications and
dismissal, media status and transport, Do Not Disturb, contact search, confirmed calls, prefilled
SMS/email composers, and maps. Access is managed in **More → Settings → Action permissions**
(notification listener, DND policy, contacts and phone).

Spotify control (Phase 3) is Spotify-specific and does not replace `media_control`. It uses the
Spotify Web API with Authorization Code + PKCE (`jude://spotify-callback`), stores tokens encrypted
with an Android Keystore AES-GCM key, and verifies playback by reading `/v1/me/player` back. A
missing `spotify.clientId` is a supported state: search and open still launch the installed Spotify
app, while playback returns a clear error instead of pretending. See **Spotify** below.

Google Workspace access is wired into the same agent through the existing `workspace-mcp`
server: Calendar, Contacts, Gmail, Tasks, Drive, Docs, Sheets, Slides, and Forms reads, plus three
confirmed writes (send mail, manage an event, create a Doc). Every other write tool is denied in
`server/workspace/opencode.json`. The backend waits for MCP catalogs before its first turn so a cold
start cannot answer "calendar isn't available".

Phase 1 (voice loop) and Phase 0 (assistant role, background mic) remain in the repo as
diagnostics.

**Scope decision (ADR 0003):** wake word and always-on listening are deferred. v1 is a usable
push-to-talk assistant with reliable STT/TTS, OpenCode-backed conversation, and real integrations.
See `docs/roadmap.md`.

**Speech (ADR 0004):** Soniox real-time STT (`stt-rt-v6`) and TTS (`tts-rt-v2`) over WebSocket,
English + Hungarian. Long-lived key stays on the laptop; the app gets single-use keys valid for
60 s. Audio leaves the device for transcription/synthesis.

**Backend (ADR 0005):** the Kotlin/JVM backend (`backend/`, module `:server`) runs OpenCode `serve`
as a child process on loopback with a generated `OPENCODE_PASSWORD`, exposes `/chat` (SSE),
`/soniox/key`, `/health`, `/device/stream`, `/device/result`, and loopback-only MCP endpoints on port
8788 (phone tools) and 8789 (feedback tools), and keeps conversation state in SQLite
(`server/state.db`). The LAN/Tailscale endpoints are behind a bearer token.

## Toolchain

| Tool | Version |
| --- | --- |
| JDK | 21 (`C:\Users\barth\scoop\apps\openjdk21`) |
| Gradle | 9.9.2 (system install, no wrapper yet) |
| AGP | 9.5.2 (built-in Kotlin, do not apply `org.jetbrains.kotlin.android`) |
| Android SDK | `%LOCALAPPDATA%\Android\Sdk`, compileSdk 36, build-tools 36.0.0 |
| Device | Redmi 12 (`23030RAC7Y`), Android 15 / API 35, HyperOS 2.0 |

## Build and run

```powershell
# backend (laptop): OpenCode child + Soniox keys
gradle :server:run

# app
gradle :app:assembleDebug
adb connect 100.91.114.120:<wireless-debug-port>
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell pm grant dev.jude.assistant android.permission.RECORD_AUDIO
adb logcat -s JUDE:*
```

The JVM backend uses Ktor on Netty, SQLite for conversations and attachment metadata, the device SSE
channel, both loopback MCP servers, chat turns with cancel and idle timeout, attachment
upload/download, Soniox key minting, and one coroutine scope that owns ordered shutdown. `:contracts`
holds the wire DTOs and tool schemas shared with the app. It reads `server/config.json`; check that
`GET /health` reports `opencode`, `events`, and `tools` true after startup.

On a first start with an empty database it still imports a legacy `server/state.json`
(conversations, sessions, attachment metadata) and copies attachment bytes. That file is no longer
produced by the backend; it only exists on machines migrated from the old Node service.

`local.properties` (git-ignored) carries everything machine-specific:

```properties
sdk.dir=C\:\\Users\\<user>\\AppData\\Local\\Android\\Sdk
soniox.apiKey=...          # long-lived key, only read by the backend now
backend.url=http://192.168.100.2:8787
backend.token=...          # matches server/config.json
spotify.clientId=...       # optional; enables Spotify search and playback
```

`server/config.json` (git-ignored, copy from `config.example.json`) holds `bind`, `port`, `token`,
`workspace`, `opencodePort`, optional `mcpPort` (default 8788; keep `server/workspace/opencode.json`
in sync if changed), optional `feedbackMcpPort` (default 8789), `feedbackRepo`, `githubToken`,
optional `attachmentsDir` (default `server/attachments`, git-ignored), and the optional `agent` name.
The backend resolves the Soniox key from `SONIOX_API_KEY` or the repo's `local.properties`, and the
GitHub token from `GITHUB_TOKEN` or `githubToken`.

`GET /health` should report
`{"ok":true,"opencode":true,"tools":true,"events":true,"phone":true,"feedback":true,"pendingCalls":0,...}`;
`tools` becomes true once the agent's MCP catalogs (phone, feedback, and Google Workspace) are
loaded, `phone` is true while the device stream is connected, and `feedback` is true when a GitHub
token is configured. Plain HTTP is used on LAN/Tailscale; the manifest enables cleartext traffic for
that reason.

## Controls

`ConversationActivity` is the only product screen. It opens in orb mode: tap the orb to talk, tap
again to send, tap while Jude is thinking or speaking to interrupt. Swipe up from the bottom bar to
swap the orb for the text composer (and up again to bring the orb back); the composer's inline mic
dictates into the field and never sends. Swipe left for a new conversation, swipe right or tap the
burger for the conversation list. The gear opens **Settings** (voice & input, integrations, action
permissions, action history, developer tests, diagnostics).

While a voice turn is listening, the orb is flanked by two controls: cancel (left) drops the turn
and its audio without asking the assistant, and pause (right) stops the microphone but keeps the
Soniox session alive; tap play or the orb to resume. **Edit as text** under the orb stops the turn
and moves the live transcript into the composer for editing instead of sending it. The plus button
in orb and text modes is the attachment entry point. Picked files upload to the backend before the
turn (`POST /attachments`, content-addressed by SHA-256) and the transcript keeps only the attachment
metadata and backend id; the phone does not retain the bytes. `GET /attachments/:id` serves a stored
file to any authorized device.

Conversations and their text transcripts are cached on the phone, and the backend is the shared
source of truth across devices on the same token. Local edits push to `PUT /conversations/:id` on a
short debounce, the app pulls `GET /conversations` when the conversation screen or list opens, and
`DELETE /conversations/:id` removes the backend copy so it is not pulled onto another device.
Conflicts are last-writer-wins by each conversation's `updatedAt`; the backend ignores an older
snapshot and the phone merges a remote one only when it is newer, so offline conversations survive
until they are first pushed. The list shows titles (first user message), message counts, and
timestamps; picking one restores its transcript and keeps using that conversation's backend
session. Every conversation gets its own OpenCode session, and a brand-new (empty) conversation
snapshot clears any stale session mapping for that id, so a fresh conversation never inherits older
turns. Action results and attachments
appear inline as small badges that expand when tapped; successful pure reads such as
`device_status` stay out of the transcript.

## Actions

The agent can act while the conversation screen is open (`phone` in `/health` must be true):

| Tool (agent sees `phone_*`) | Example |
| --- | --- |
| `set_timer` | "set a 10 minute timer" |
| `set_alarm` | "wake me at 7:30 tomorrow" |
| `control_torch` | "turn on the flashlight" |
| `set_volume` | "media volume 30 percent" |
| `open_app` | "open Spotify" |
| `open_url` | "open example.com" |
| `device_status` | "how much battery do I have?" |
| `list_reminders` | "what timers do I have?" |
| `cancel_reminder` | "cancel the pasta timer" |
| `list_notifications` | "any notifications?" |
| `read_sms` | "did anyone text me about the appointment?" |
| `dismiss_notification` | "clear that notification" |
| `media_status` | "what's playing?" |
| `media_control` | "pause the music" |
| `set_dnd` | "turn on priority mode" |
| `search_contacts` | "find Anna's number" |
| `call_contact` | "call Mama" |
| `compose_sms` | "text Anna that I'm late" |
| `compose_email` | "email me a note" |
| `open_maps` | "show coffee near me" or "navigate to the mall" |
| `spotify_status` | "is Spotify connected?" |
| `spotify_search` | "find Daft Punk on Spotify" |
| `spotify_play` | "play One More Time" |
| `spotify_pause` | "pause Spotify" |
| `spotify_next` | "skip this song" |
| `spotify_previous` | "play the previous track" |
| `spotify_open` | "open Spotify" |
| `request_confirmation` | the agent asks before a Google write |

Requirements: the phone must reach the backend (set `backend.url` in `local.properties`). Torch,
volume, status, and Jude-owned timers/alarms work with the screen off; `open_app`, `open_url`,
`compose_sms`, `compose_email`, and `open_maps` need the Jude screen visible because Android blocks
background activity launches. Notifications, media transport, and DND need the user to enable
notification access and DND access in the system screens linked from **Settings → Action
permissions**;
contact search and calls need the contacts and phone runtime permissions. `read_sms` reads the SMS inbox when the restricted `READ_SMS` grant is provided (adb `pm grant` on a personal sideload); without it, it falls back to texts captured from the default SMS app's notifications. It never sends. The bridge is a loopback
MCP server (`127.0.0.1:8788`) plus an SSE device channel, kept alive by a foreground service and
restarted after boot when enabled; see `docs/actions.md` for schemas, limits, and the action
settings.

Trust layer: `request_confirmation` shows a form-style Allow / Cancel sheet and blocks the tool call
for up to 120 s, returning `{allowed: false}` on Cancel or timeout. The sheet renders a category,
title, optional summary, one label/value row per field, an optional note, and an action verb on the
button (`kind`, `fields`, `note`, `allowLabel`); `message` alone still works. A tool marked
`confirm = true` in `contracts/.../PhoneTools.kt` shows the same sheet, built from its arguments, before
its executor runs and returns `cancelled by user` on Cancel. The `jude` prompt requires
`phone_request_confirmation` before every Google write (mail, calendar changes, Doc creation) and
requires the agent to report a denied action as not done. Phone-side actions use the catalog flag
instead: `call_contact` and `set_dnd` set `confirm: true`, so the phone asks automatically and the
agent must not call `phone_request_confirmation` for them. `compose_sms` and `compose_email` only
open prefilled drafts and need no confirmation. Google writes are laptop-side, so they rely on the
prompt-level call
instead; `server/workspace/opencode.json` still denies every non-allowlisted Google write by
permission rule.

MCP endpoint check (no phone needed):

```powershell
Invoke-RestMethod http://127.0.0.1:8788/mcp -Method Post -ContentType application/json `
  -Body '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

## Feedback

The `jude` agent can file structured bug reports, feature requests, and general feedback on the
repo's GitHub issues. It calls `feedback_file_issue` with the fields required by the matching issue
template: bugs need area, summary, steps, expected and actual behavior, frequency, and severity;
features need area, problem, proposal, use case, and importance; general feedback needs area and a
message. The server composes the Markdown body and attaches device model, Android version, Jude
version, locale, and a timestamp automatically.

The backend shows an Allow / Cancel sheet on the phone and sends nothing unless the user allows it.
The permission prompt is enforced on every call, not by prompt wording alone: a decline, timeout, or
missing phone connection returns `ok: false` and no GitHub request happens. Labels are applied
automatically (`bug`, `enhancement`, or `feedback`). Manual reports use the issue forms in
`.github/ISSUE_TEMPLATE`; the assistant files the same structure.

Setup, once per laptop:

1. Create a GitHub fine-grained token limited to this repository with **Issues: write**.
2. Put it in the environment (`GITHUB_TOKEN`) or `server/config.json` (`githubToken`); the token
   never goes to the phone, OpenCode, or the issue body.
3. Keep `feedbackRepo` set to `owner/repo` (default `gojoGS/jude`) and restart the backend.
4. Confirm `GET /health` reports `"feedback": true`.

Without a token the tool returns a clear "not configured" error and does not ask the user. See
`docs/feedback.md` for the tool contract, permission flow, and failure modes.

## Spotify

Spotify control runs on the phone, not the laptop. Authorization uses Spotify's Authorization Code
flow with PKCE: scopes `user-read-playback-state`, `user-modify-playback-state`, and
`user-read-currently-playing`; redirect URI `jude://spotify-callback`; no client secret. Tokens are
stored as AES-GCM ciphertext under an Android Keystore key (not plaintext preferences, not logs).
An expired token refreshes before use; a 401 triggers exactly one refresh, then a clean "sign-in
expired" error.

Setup, once per machine:

1. Open <https://developer.spotify.com/dashboard>, log in, and create an app.
2. Add the exact redirect URI `jude://spotify-callback`.
3. Add `spotify.clientId=<client id>` to `local.properties` and rebuild.
4. Open **More → Settings → Integrations → Connect Spotify** and approve access.

Playback control requires Spotify Premium and an active Spotify device. Without a client ID, or
before connecting, `spotify_search` and `spotify_open` still open the installed app (search is
prefilled), but `spotify_play`, `spotify_pause`, `spotify_next`, and `spotify_previous` return a
clear error and never claim success. The connection and every tool above were verified on-device on
2026-11-22 (media volume kept at 0). `spotify_pause` is idempotent, and skip on a single track
explains that it needs an album or playlist. The Spotify tools live beside `media_status`/`media_control`,
which keep working unchanged.

## Google Workspace

The `jude` agent reuses the user's local `google-workspace` MCP server (`uvx workspace-mcp`) from
the global OpenCode config. `server/workspace/opencode.json` grants reads and a three-tool write
allowlist (ADR 0008). Try "what's on my calendar tomorrow?", "do I have a contact named …?", "any
unread email?", "email me that with subject …", "put lunch in my calendar tomorrow at noon", or
"create a doc called …". Jude answers with a short spoken summary, not full email bodies.

| Allowed | Denied |
| --- | --- |
| Calendar events and calendars, contacts, Gmail search/read, Tasks, Drive search/read, Docs, Sheets, Slides, Forms, shareable links | Every other write: Drive files/folders, Forms, Slides, Sheets, contacts, tasks, doc/sheet edits, imports, Drive downloads |
| Confirmed writes: send mail (`send_gmail_message`), create/update/delete events (`manage_event`), create a Doc (`create_doc`) | — |

The three write tools are allow rules placed after the broad deny rules, because the last matching
rule wins. Before any of them the agent must call `phone_request_confirmation` with the critical
facts (recipient + subject, event title + local time, or doc title) and proceed only when the phone
returns `allowed: true`. Cancel or a timeout means no write and a plain "it was not done" reply.
Email recipients are never invented; the exact address is repeated in the confirmation. Calendar
times use local `Europe/Budapest` time with the timezone passed to Google. `manage_event` is one
tool for create, update, and delete, so the permission cannot tell them apart — the confirmation is
the only guard (see ADR 0008). After a calendar change the agent reads the event back with
`get_events`.

The agent is pinned to `opencode-go/deepseek-v4.1-flash`. The backend waits up to 45 s for the phone
and Google MCP servers to connect before the first prompt; without that wait, a cold start would
give the model no Google tools and it would answer that calendar access is unavailable.
Google access lives on the laptop, so the phone needs the backend online but no Google account on
the device. Writes need the conversation screen open, because the confirmation sheet is hosted
there. See `docs/actions.md` for verification notes, ADR 0007 for the read boundary, and ADR 0008
for the write allowlist.

## Switch the default assistant (spike only)

```powershell
adb shell settings put secure voice_interaction_service dev.jude.assistant/.JudeVoiceInteractionService
adb shell settings put secure assistant dev.jude.assistant/.JudeVoiceInteractionService
```

Restore Google:

```powershell
adb shell settings put secure voice_interaction_service com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
adb shell settings put secure assistant com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
```

Windows Firewall must allow inbound TCP 8787 for the backend; Tailscale access also requires the
phone's Tailscale to be online (LAN works without it).

## HyperOS gotchas

- `adb install` fails with `INSTALL_FAILED_USER_RESTRICTED` until **Install via USB** is enabled in
  Developer options (may require a signed-in Mi account).
- Wireless debugging port changes per session; re-pair on `cannot connect`.
