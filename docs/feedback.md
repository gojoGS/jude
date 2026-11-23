# Feedback MCP

Let the `jude` agent file bug reports and feature requests on GitHub without leaving the
conversation. The MCP server runs inside `server/jude-backend.mjs` on a loopback port, so the
GitHub token stays on the laptop.

## Why a separate server

The phone MCP server (`phone_*`) executes actions on the device and cannot create GitHub issues.
The feedback server is the laptop-side write path: it owns the GitHub credentials and the
permission gate, and OpenCode sees one extra tool named `feedback_file_issue`.

Both servers are started by the backend:

| Server | URL | Tools |
| --- | --- | --- |
| `phone` | `http://127.0.0.1:8788/mcp` | `phone_*` |
| `feedback` | `http://127.0.0.1:8789/mcp` | `feedback_*` |

`server/workspace/opencode.json` registers both and allows `feedback_*` for the `jude` agent. All
other tools stay under the existing default-deny rule.

## Tool contract

`feedback_file_issue` takes:

| Field | Type | Limits |
| --- | --- | --- |
| `kind` | `"bug"` or `"feature"` | required |
| `title` | string | 1-120 characters after trimming |
| `body` | Markdown string | 1-8000 characters after trimming |

The server trims both strings, rejects unknown fields, and maps the kind to a label: `bug` becomes
`bug`, `feature` becomes `enhancement`. If the repository does not define those labels, the server
retries once without labels so the report is still filed. It returns:

```json
{
  "ok": true,
  "message": "Filed bug report #42.",
  "data": { "number": 42, "url": "https://github.com/owner/repo/issues/42", "repo": "owner/repo", "kind": "bug" }
}
```

On failure, `ok` is false and `message` explains why. The model must not claim an issue was filed
unless `ok` is true.

## Permission gate

Every call asks the user, every time. `fileFeedbackIssue` in `server/feedback.mjs` enforces the
order:

1. Validate the input.
2. Check that a GitHub token and repo are configured.
3. Call `phone_request_confirmation` with a short title and a one-line message that includes the
   issue title and repository.
4. Only when the phone answers `{ "allowed": true }`, POST to the GitHub issues API.
5. A decline, timeout, or missing phone connection returns `ok: false`; no HTTP request is made.

There is no `confirmed` or `skipPermission` argument. A model cannot bypass the sheet by changing
the tool arguments, and a retry after a decline asks again instead of silently filing.

The confirmation uses the existing `phone_request_confirmation` path, so it needs Jude open on the
phone and respects the **Confirmation prompts** action setting. The `jude` system prompt also says
not to call `phone_request_confirmation` manually before `feedback_file_issue`, because the tool
already does it.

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
returns a configuration error and does not prompt the user.

## Security notes

- The MCP listener binds to `127.0.0.1` and rejects browser origins and non-loopback `Host`
  headers, so a web page cannot drive it through CSRF or DNS rebinding.
- The tool body is capped at 8000 characters and the title at 120, keeping a spoken report small
  enough to review in the confirmation sheet.
- The model is told never to include secrets, tokens, phone numbers, addresses, full email
  contents, or other private data in an issue. The server cannot reliably redact free-form text,
  so the permission sheet is the backstop.
- Filing is not idempotent by design. If GitHub times out, the agent may retry, but every retry
  asks the user again; the tool does not invent a "maybe filed" success.

## Tests

`server/feedback.test.mjs` covers parsing, denial, missing configuration, label mapping, payload
shape, and that GitHub errors do not echo the token:

```powershell
node --test server/feedback.test.mjs
```
