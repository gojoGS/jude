# ADR 0007 — Read-only Google Workspace through the local MCP server

Date: 2026-11-21
Status: accepted

## Context

The laptop already runs `workspace-mcp` (`uvx workspace-mcp`) as an OpenCode MCP server for the
user's own Google account, with OAuth credentials in the global config. The phone assistant should
answer questions about calendar, contacts, and mail without adding Google sign-in, OAuth client
handling, or an SDK to the Android app.

## Decision

1. Reuse the existing global `google-workspace` MCP server. Do not embed Google credentials or API
   clients in the app or backend.
2. Grant the `jude` agent `google-workspace_*` reads, then deny writes explicitly:
   `send_gmail_message`, `manage_*`, `create_*`, `modify_*`, `import_*`, and
   `get_drive_file_download_url`. The last matching permission rule wins.
3. Keep the voice contract: short spoken summaries, not raw email bodies or documents.
4. Wait for the needed MCP catalogs before the first prompt. `phone` is required;
   `google-workspace` is optional. If Google is configured but slow, the first turn waits up to
   45 s; if it is not configured at all, phone-only use starts after 5 s.
5. Pin the agent model to a tool-reliable model (`opencode-go/deepseek-v4.1-flash`). A smaller
   default model looped on invalid `get_events` arguments until it hit the step limit.

## Alternatives rejected

- **Google APIs directly in the backend:** reimplements OAuth/token refresh and duplicates a working
  MCP server.
- **Google sign-in in the Android app:** credentials on the phone, more permissions, and two sources
  of truth.
- **Write access in the first pass:** sending mail or changing events from a misheard voice command
  is a real failure mode. Reads are useful immediately and safe to verify silently.

## Consequences

- Google access is laptop-side. The phone needs the backend online, but no Google account on the
  device.
- The integration depends on the user's global OpenCode MCP config. If `workspace-mcp` is removed or
  unauthenticated, Jude starts without Google tools.
- Write tools are blocked by OpenCode permissions, not prompt text.
- The first turn after a backend restart may wait up to ~15 s while MCP catalogs load; `/health`
  reports `tools` so the app can show readiness.
- Writes can be added later behind a named allowlist and an explicit spoken confirmation. Done for
  three tools in ADR 0008; every other write stays denied here.
