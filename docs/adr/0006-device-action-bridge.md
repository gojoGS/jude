# ADR 0006 — Phone actions through an MCP bridge

Date: 2026-11-21
Status: accepted for Phase 4a

## Context

The agent runs in OpenCode on the laptop. Android APIs run on the phone. Tool calls must cross
that boundary, and the phone is behind NAT/Tailscale with no inbound listener. The app already
holds an authenticated outbound connection to the backend for chat.

## Decision

1. The backend hosts a **loopback-only, stateless MCP Streamable HTTP server** on port 8788.
   OpenCode connects to it as a remote MCP server named `phone`; tools appear as `phone_*`.
2. The phone keeps an SSE stream open to `GET /device/stream` from a `specialUse` foreground
   service (`DeviceBridgeService`), started by the conversation screen and restarted on boot when
   background actions are enabled. The backend writes `{type:"call", callId, tool, args}` frames.
3. The phone executes the action through `DeviceActions` and posts
   `{callId, ok, message, data}` to `POST /device/result`. The backend resolves the pending MCP
   call; timeout is 8 seconds.
4. The `jude` agent keeps a deny-all permission base and allows only `phone_*`. No filesystem,
   shell, web, or subagent access.

MCP is unauthenticated because it binds `127.0.0.1` and runs beside OpenCode. The phone-facing
endpoints keep the existing bearer token. When the phone is not connected, tools return an error
instead of hanging or pretending.

## Alternatives rejected

- **Phone-hosted HTTP server:** inbound port, NAT traversal, battery cost, and a new attack surface.
- **WebSocket device channel:** adds a dependency and a framing layer; SSE + POST is enough for
  one request/response at a time.
- **Backend parses the agent's prose for commands:** no structured result, no error handling,
  unsafe.
- **Phone-side local intent parser:** duplicates the model's language understanding and cannot
  compose actions.

## Consequences

- The model calls real tools and sees real results, including "phone not connected".
- The bridge lives in a `specialUse` foreground service, so screen-off/background actions work and
  boot restarts it when enabled. UI intents still require a visible activity.
- Timers and alarms are owned by Jude (AlarmManager + notification), so they work in the background
  and can be listed and cancelled. Volume and device status read back state.
- Action switches, a master switch, background bridge toggle, and an app blocklist live in
  **More → Settings → Action permissions**. They are enforced on the phone, not just described to the model.
- Adding a capability is a schema entry plus an executor, not a new channel.
