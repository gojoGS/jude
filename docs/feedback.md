# Feedback MCP

Structured bug reports, feature requests, and general feedback from the `jude` agent to the
repository's GitHub issues. The MCP server runs inside the Kotlin/JVM backend on a loopback port,
so the GitHub token stays on the laptop.

The phone files the same structure that the repository issue forms use. Templates live in
`.github/ISSUE_TEMPLATE`: `bug.yml`, `feature.yml`, and `feedback.yml`. Manual filing uses the
forms; the assistant uses the MCP tool and the server composes the matching body.

## Why a separate server

The phone MCP server (`phone_*`) executes actions on the device and cannot create GitHub issues.
The feedback server is the laptop-side write path: it owns the GitHub credentials, the per-report
permission gate, and the structured body. OpenCode sees one extra tool named
`feedback_file_issue`.

Both servers are started by the backend:

| Server | URL | Tools |
| --- | --- | --- |
| `phone` | `http://127.0.0.1:8788/mcp` | `phone_*` |
| `feedback` | `http://127.0.0.1:8789/mcp` | `feedback_*` |

`server/workspace/opencode.json` registers both and allows `feedback_*` for the `jude` agent. All
other tools stay under the existing default-deny rule.

## Tool contract

`feedback_file_issue` requires `kind`, `title`, `summary`, and `area` for every kind. Bug reports
add the reproduction fields; feature requests add the proposal fields.

| Field | Kind | Limits |
| --- | --- | --- |
| `kind` | all | `bug`, `feature`, or `feedback` |
| `title` | all | 5-120 characters |
| `summary` | all | 10-2000 characters |
| `area` | all | 2-60 characters |
| `steps` | bug | 10-3000 characters, required |
| `expected` | bug | 5-1000 characters, required |
| `actual` | bug | 5-1000 characters, required |
| `frequency` | bug | `always`, `often`, `sometimes`, `once` |
| `severity` | bug | `low`, `medium`, `high`, `blocker` |
| `proposal` | feature | 10-3000 characters, required |
| `useCase` | feature | 10-2000 characters, required |
| `alternatives` | feature | optional, up to 2000 characters |
| `importance` | feature | `nice-to-have`, `important`, `critical` |
| `context` | all | optional, up to 2000 characters |

Strings are trimmed. Empty required fields, unknown kinds, missing kind-specific fields, and
oversized values fail before the confirmation sheet. There is no free-form `body` argument, so a
model cannot skip the required sections.

The server composes Markdown with fixed headings:

- Bug: Area, Summary, Steps to reproduce, Expected behavior, Actual behavior, Frequency, Severity,
  Environment, and optional Additional context.
- Feature: Area, Problem or need, Proposed behavior, Use case, optional Alternatives considered,
  Importance, Environment, and optional Additional context.
- Feedback: Area, Feedback, Environment, and optional Additional context.

Labels map to `bug`, `enhancement`, and `feedback`. If the repository lacks a label, the server
retries once without labels so the report is still filed.

## Automatic context

Before the confirmation sheet, the backend calls the phone's `device_status` tool and attaches:

- device model
- Android release and API level
- Jude version and version code
- locale
- report timestamp

The model is told not to invent or duplicate environment details. If the phone status call fails,
the report still proceeds with `unknown` values.

## Permission gate

Every call asks the user, every time. `FeedbackService.fileIssue` in
`backend/src/main/kotlin/dev/jude/server/Feedback.kt` enforces the order:

1. Validate the input.
2. Check that a GitHub token and repo are configured.
3. Collect device context.
4. Compose the issue body.
5. Call `phone_request_confirmation` with the issue title, a kind (`Bug report`, `Feature
   request`, or `Feedback`), one structured field per report section (problem, proposal, use
   case, importance, steps, expected, actual, frequency, severity, context), and `File issue` as
   the allow label. Values are clipped to the phone's 160-character field limit.
6. Only when the phone answers `{ "allowed": true }`, POST to the GitHub issues API.
7. A decline, timeout, or missing phone connection returns `ok: false`; no HTTP request is made.

There is no `confirmed` or `skipPermission` argument. A retry after a decline asks again instead
of silently filing.

The confirmation uses the existing `phone_request_confirmation` path, so it needs Jude open on the
phone and respects the **Confirmation prompts** action setting. The `jude` system prompt tells the
agent to gather missing required fields with one short follow-up and never invent them.

## Configuration

Add to `server/config.json` (git-ignored):

```json
{
  "feedbackMcpPort": 8789,
  "feedbackRepo": "gojoGS/jude",
  "githubToken": "github_pat_..."
}
```

`GITHUB_TOKEN` in the environment wins over `githubToken`. Use a fine-grained token limited to the
target repository with **Issues: write**. The token is only sent to `api.github.com`; it never
appears in the confirmation sheet, tool result, issue body, phone, or logs.

`GET /health` reports `"feedback": true` when a token is configured. Without a token the tool
returns a configuration error and does not prompt the user. The `feedback` label must exist for
general feedback to keep its label; create it once in the repository settings.

## Security notes

- The MCP listener binds to `127.0.0.1` and rejects browser origins and non-loopback `Host`
  headers, so a web page cannot drive it through CSRF or DNS rebinding.
- Field limits keep a spoken report small enough to review and prevent oversized payloads.
- The model is told never to include secrets, tokens, phone numbers, addresses, full email
  contents, or other private data. The server cannot reliably redact free-form text, so the
  permission sheet is the backstop.
- Filing is not idempotent by design. If GitHub times out, the agent may retry, but every retry
  asks the user again; the tool does not invent a "maybe filed" success.

## Tests

`backend/src/test/kotlin/dev/jude/server/FeedbackTest.kt` covers structured parsing, required
kind-specific fields, body rendering, automatic context, structured confirmation fields, and label
mapping:

```powershell
gradle :server:test --tests "dev.jude.server.FeedbackTest"
```
