# ADR 0005 — Backend bridge for OpenCode and Soniox keys

Status: accepted; original Node implementation replaced by the JVM backend in `backend/`.
Date: 2026-11-21.

## Context

Phase 1 put Soniox STT/TTS on the device using a debug-only static key. Phase 2 needs:

- conversation handled by OpenCode (agent runtime) with context across turns;
- no long-lived Soniox key in the APK;
- a phone client that can stay simple while OpenCode is reached over the network.

OpenCode's HTTP API requires authentication (Basic `opencode:<server password>`). `opencode serve`
normally prints that password at startup, but the line is not guaranteed (it depends on how the
server is launched), so the backend supplies its own. The managed background service keeps its
password in private configuration. Exposing it to the phone would hand full agent/tool access to any
client on the network and tie the app to OpenCode API churn (streaming events, session inbox
semantics).

## Decision

The original implementation ran a small Node service on the laptop. The JVM backend keeps the same
contract and does the following:

1. spawns its own `opencode serve` child on `127.0.0.1:4097` with a generated password in
   `OPENCODE_PASSWORD`, so it never has to scrape unreliable startup output, and speaks to it with
   Basic auth;
2. exposes a minimal, voice-shaped API to the phone on `:8787`, protected by a shared bearer token;
3. mints Soniox temporary API keys from the long-lived key (read from `SONIOX_API_KEY` or the repo's
   `local.properties`) and returns only the short-lived key;
4. subscribes once to OpenCode's `/api/event` SSE stream and maps `session.text.delta`,
   `session.execution.succeeded|failed|interrupted` to a per-turn SSE stream.

Endpoints:

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/health` | liveness: OpenCode child, event stream, conversation count |
| POST | `/soniox/key` | `{usageType:"stt"|"tts"}` -> `{apiKey, expiresAt}` (single-use, 60 s, 300 s session cap) |
| POST | `/chat` | `{conversationId?, text}` -> SSE `start`, `delta`, `done`/`cancelled`/`error` |
| POST | `/chat/cancel` | interrupt the running turn |
| POST | `/conversation/reset` | drop the conversation -> OpenCode session mapping |

Conversation state (OpenCode session ID) is persisted in SQLite (`server/state.db`), so app or
backend restarts keep context. The removed Node implementation used `server/state.json`; the JVM
backend imports it once on an empty database. OpenCode sessions run in `server/workspace` with a
dedicated `jude` agent
(`server/workspace/opencode.json`): voice-appropriate system prompt, `steps: 6`, a deny-all
permission base, `phone_*` actions, and read-only Google Workspace access.

The `jude` session agent is passed explicitly on session creation (`agent: "jude"`), so it does not
depend on the user's global default agent.

## Authentication and transport

- Phone -> backend: `Authorization: Bearer <token>` from `server/config.json`
  (`local.properties` -> `backend.token` -> `BuildConfig.BACKEND_TOKEN`).
- Backend -> OpenCode: loopback + Basic auth; the password never leaves the machine.
- Phone -> Soniox: short-lived key directly to `wss://stt-rt.soniox.com` /
  `wss://tts-rt.soniox.com` (lowest latency, no audio through the laptop).
- Transport is plain HTTP over LAN/Tailscale, so the manifest sets `usesCleartextTraffic="true"`.
  Acceptable for a personal single-user setup with a bearer token; move to HTTPS (or a Tailscale
  HTTPS endpoint) before any wider distribution.

## Consequences

- The phone holds no long-lived secrets; leaked temporary keys are single-use and expire in 60 s.
- Backend restarts recover: OpenCode child respawns, event stream reconnects, sessions are persisted.
- The backend is now the place to add capabilities (Spotify, Google, Android intents) in later
  phases, instead of spreading them through the app.
- One extra hop on the laptop adds milliseconds, not noticeable next to model latency.
- Windows Firewall must allow inbound TCP 8787; Tailscale access also needs the phone's Tailscale
  to be online. If the phone is on the same LAN, `backend.url` can use the LAN address.
- OpenCode event subscription is live-only: events emitted while the backend is disconnected are
  missed, and a turn started in that window can hang until the app cancels. A `/message` fallback
  on reconnect is a future improvement.
