# ADR 0008 — Confirmed Google Workspace writes

Date: 2026-11-22
Status: accepted

## Context

ADR 0007 gave the `jude` agent read access to the user's Google Workspace and denied every write.
Reads cover most voice requests, but "email me that", "put it in my calendar", and "write that down"
are core assistant tasks. A blanket write ban forces the user to switch apps for them.

The action trust layer (ADR 0006, `docs/actions.md`) already gives the agent a way to ask the person
on the phone for Allow / Cancel before a sensitive call: `phone_request_confirmation`, backed by the
`ConfirmationGate` sheet and a 120 s block. That is the same human-in-the-loop point Google writes
need, without adding an Android Google SDK or a second OAuth client.

## Decision

1. Allow exactly three Google write tools, by name, after the existing deny rules in
   `server/workspace/opencode.json` so the last matching rule wins:
   - `google-workspace_send_gmail_message`
   - `google-workspace_manage_event`
   - `google-workspace_create_doc`
2. Keep the broad denies for every other write: `create_drive_file`, `create_drive_folder`,
   `create_form`, `create_presentation`, `create_spreadsheet`, `manage_contact`, `manage_task`,
   `modify_doc_text`, `modify_sheet_values`, `import_*`, and `get_drive_file_download_url`.
   Read permissions and the `phone_*` allow are unchanged. Shell, edit, subagent, skill, and web
   tools stay denied by the leading `*` deny.
3. Require `phone_request_confirmation` before every Google write. The prompt must put the critical
   facts in structured fields: recipient address and subject for mail, event title and local start
   time for calendar, document title for Docs. The write tool is called only when the result contains
   `allowed: true`; on `false` the agent does not call it and says it was not done.
4. Mail: never invent or guess a recipient. Use the exact address the user gave and repeat it in a
   confirmation field. Calendar: use local `Europe/Budapest` time and pass `timezone` with offset-free
   `start_time`/`end_time` so the offset is resolved by Google, not guessed by the model.
5. After a write, report exactly what was sent or created, and read a new or changed event back with
   `google-workspace_get_events` before claiming success.
6. Keep the trust-layer flow: the Allow / Cancel sheet renders the title, a one-line summary, and one
   label/value row per critical fact, so each part of the request is readable on its own.
   `request_confirmation` results are still shown as a transcript chip and stored in Action history.

## Tool-level limitation

OpenCode permissions match a tool name, not its arguments. `manage_event` is one tool for `create`,
`update`, `delete`, `move`, and `rsvp`, so allowing it also allows deleting an event. There is no
argument-level permission rule, and no way to restrict it to `action:"create"` from
`server/workspace/opencode.json`. The only guard between a misheard "delete my afternoon" and a real
deletion is the confirmation sheet. That is why the prompt must name the exact event and its time
for every `manage_event` call, and why the sheet cannot be skipped or disabled for Google writes.

The same shape applies to `send_gmail_message` (send, reply, forward are one tool) and `create_doc`
(content is a free-text argument). Confirmation covers the intent; permission covers the tool.

## Alternatives rejected

- **Keep writes fully denied.** Safe, but drops the most useful assistant actions and leaves the
  trust layer with no real user.
- **Allow every `google-workspace_*` write.** A wrong recipient or a deleted event is expensive and
  not always undoable. A named allowlist keeps the blast radius small.
- **Argument-level filtering in a plugin or proxy.** More moving parts and a second policy language
  for three tools; the confirmation prompt is the intended control.
- **Compose in Gmail / Calendar UI instead of sending.** No silent write, but then Jude has not
  actually done the task, which is the point of the agent.

## Consequences

- The agent can send mail, create/update/delete calendar events, and create Docs, but only after an
  on-phone confirmation; a denied or timed-out confirmation has no side effect.
- `manage_event` deletes are as reachable as creates, mitigated only by the confirmation fields.
- Every Google write requires the Jude conversation screen to be open, since the sheet is hosted by
  `ConversationActivity`. With the screen off or another app in front, the write fails safely with
  "needs the conversation screen open".
- Google credentials still stay on the laptop; the phone only sees the confirmation text and the
  final summary.
- Verification writes (2026-11-22) are recorded in `docs/actions.md`.
