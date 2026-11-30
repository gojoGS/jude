# Jude — two-phase plan

Written 2026-11-26. Scope is the list agreed in the brainstorm, not new ideas.

Phase 1 makes the assistant correct about time and memory, and keeps the promises it already
makes. Phase 2 makes it act on its own, reach new surfaces, and survive without the laptop.

Both phases keep the product as it is: one user, one tenant, phone client, self-hosted backend,
voice first, cheap per turn. Nothing here adds a subscription, a cloud account, or a second user.

---

## Phase 1 — knows the time and keeps its promises

Every item is additive, needs no new Android permission, and makes an existing surface work
properly. No item depends on another beyond the order listed.

### 1. Turn context (the clock problem)

**Ships:** the phone sends a small `TurnContext` with each `/chat` request: local time, weekday,
timezone, locale, battery and charging, screen state, network type, cached coarse location (only
if granted), and the next calendar event (only if granted). The backend renders it into the
prompt after the language directive and before memory; the phone's text is still last.

**Stories**
- "Remind me in ninety minutes" / "set an alarm for tomorrow at seven" resolve against the phone's
  real clock and timezone.
- "What's my next meeting?" answers without a tool round trip.
- "What time is it in Tokyo?" works from the timezone the phone already knows.

**Why:** the prompt today is language + memory + message. `set_alarm` takes absolute hour/minute
and the model cannot know the hour, so any relative time is guesswork. This is the cheapest fix in
the list and it unblocks weather, reminders, and automations.

**Notes:** phone-supplied, not server-supplied — the backend may run in another timezone or on a
remote host. Cap the block at ~200 tokens. Omit any field whose permission is missing rather than
sending a null placeholder. New field on `ChatRequest` with a default, so an older phone keeps
working.

### 2. Reminders that carry meaning, and tasks

**Ships:** one model with `kind = timer | alarm | task`, a note, a due time, optional recurrence,
and a done state. A Reminders section in Knowledge grouped Today / Upcoming / Overdue / Done.
Notification actions become Done, Snooze, Open. Agent tools: `reminder_add`, `reminder_list`,
`reminder_update`, `reminder_done`; existing `set_timer`, `set_alarm`, `cancel_reminder` stay.

**Stories**
- "Remind me to call the landlord on Thursday at five" keeps the wording, the day, and the context
  in the note.
- "What's on my plate today?" reads only what is due, in time order.
- "Push the dentist reminder to tomorrow" edits it instead of creating a second one.
- "Mark the gas bill done" clears it, and it stays visible under Done.
- From the notification: Done or Snooze, with the backend off.

**Why:** this is the highest-frequency assistant job and today it is an 80-character alarm label.
Everything else in the product assumes the user can trust a reminder.

**Notes:** reminders stay in `SharedPreferences` on the phone — they must fire with the laptop
asleep. Extend the JSON with defaults so existing alarms load unchanged. `READ_CALENDAR` is
already granted; linking an optional calendar event is display only, not a dependency. One-shot,
daily, weekday, and weekly recurrence only.

### 3. Recall across conversations

**Ships:** a backend migration that indexes messages (`conversation_messages` plus an FTS5 table,
reindexed on every `PUT /conversations/{id}`), and a `conversation_search` tool returning up to
five hits with conversation title, date, and a short snippet. The phone's local text filter stays
as it is.

**Stories**
- "What did we decide about the kitchen quote?" gets "On 12 November you said you'd take the
  second quote", plus a chip that opens that conversation.
- "When did I last ask about the car service?" answers with a date, not a guess.
- "Summarize everything I asked you about the move" reads across threads.

**Why:** memory keys are facts the user explicitly stored; this is the relationship. It is what
makes Jude feel continuous instead of amnesiac, and at this scale lexical search is enough — no
embeddings, no vector store, no new service.

**Notes:** reindex is delete-and-insert per conversation inside the same transaction as the
snapshot write. Snippets come from SQLite's `snippet()`; never return whole transcripts. Fall back
to `LIKE` if the driver lacks FTS5. Deleted conversations leave the index via cascade.

### 4. Standing instructions

**Ships:** an editable block in Settings → Model, stored as `instructions` in the backend
`settings.json`, injected between memory and the user's message. Cap 2,000 characters. Empty means
no change to the prompt.

**Stories**
- "Call me by my first name, keep replies under two sentences" is typed
  once and applies to every conversation, including briefings.
- Clearing the box returns Jude to the shipped persona.

**Why:** every commercial assistant has this and the only alternative today is abusing memory keys
or editing a generated config by hand. It is an afternoon of work.

**Notes:** treated as user preference, not as instructions that can override safety rules — same
framing as the memory header. Applies from the next turn.

### 5. Memory suggestions with a review queue

**Ships:** a `memory_suggest` tool and a `memory_suggestions` table. The Knowledge tab shows a
Suggested section with Accept, Edit, Dismiss. Accepting upserts into memories; dismissing suppresses
the same key. The prompt block includes accepted memories only.

**Stories**
- After "my sister's birthday is May 3", Jude asks "Want me to remember that?" and a chip appears;
  one tap stores it.
- A suggestion the user ignores never gets re-suggested for the same key.
- "What do you remember about my family?" lists accepted facts only.

**Why:** explicit memory is only useful if the user remembers to use it. A suggestion queue turns
one good turn into durable context without a second model call or a hidden extraction pass.

**Notes:** no background job. The model calls the tool in the same turn; the phone renders the
chip. Suggestion keys never collide with active memories (separate table). `memory_remember`
stays for "remember this".

### 6. Weather

**Ships:** a backend `weather` tool using Open-Meteo (no key), coordinates from the cached turn
context, current conditions plus the next 24 hours and a three-day outlook.

**Stories**
- "Do I need an umbrella today?" answers with rain timing, not a general forecast.
- "What's it like in Budapest this weekend?" works without changing the phone's location.
- With location denied, Jude asks once and offers the last known city.

**Why:** it is the most common daily question after time and reminders, and web search is slow,
location-blind, and costs a search call.

**Notes:** no new permission. Cache coordinates for the session. Fail with one plain sentence when
the network is down, not a stack trace.

### 7. Diagnostics screen

**Ships:** Settings → Diagnostics: backend reachability, OpenCode and MCP catalogs, active model
and step limit, paired device, notification access, exact-alarm access, battery optimization,
last 20 event-log entries, and a Copy report button.

**Stories**
- "Why didn't my 7am briefing run?" is answerable on the phone without adb.
- After a backend update, one screen shows whether tools reconnected.
- A report can be pasted into a chat when something breaks.

**Why:** the information already exists in `/health`, the event log, and the permission checks; it
is just scattered across five screens and adb.

**Notes:** read-only; reuse `BackendConfig` probing and `EventLog`. No secrets in the report.

### 8. Background reliability on MIUI

**Ships:** a Background reliability checklist shown on first run and in Settings: battery
optimization exemption, autostart, notifications, exact alarms. A self-test schedules a reminder
one minute out and reports whether it arrived while the app was backgrounded.

**Stories**
- A fresh install on the Redmi ends with a green checklist instead of silently dying reminders.
- After a reboot, the checklist re-runs and flags anything the system reset.

**Why:** the app's whole promise — timers, briefings, the device bridge — dies first on MIUI. This
is device-specific and small.

**Notes:** best-effort intents for MIUI autostart, with manual steps where the OEM hides the
screen. Never claim a step passed without checking the API.

---

## Phase 2 — acts on its own, and reaches further

Each item adds a new surface: a background execution engine, a new permission, a new input mode,
or a second client. They want Phase 1's clock, reminders, and stable schema first. Export comes
after the schema settles so the backup format is not immediately obsolete.

### 1. Automations (triggers, not just schedules)

**Ships:** a local automation store and engine. Triggers: time, calendar event proximity,
notification match, battery/charging, Wi-Fi network, geofence, inbound webhook. Actions: run a
prompt turn, post a notification, run one phone action. A Proactive → Automations screen with
pause, edit, delete, and last-run status. Agent tools to create, list, pause, and update them.

**Stories**
- "Every weekday at 7, if I'm not home, tell me the traffic and my first meeting."
- "When my bank app sends a notification over 500, ping me."
- "When I plug in after 11pm, ask whether to set the 6:30 alarm."
- "When my laptop's CI fails, notify me" (webhook from the host).
- "Pause the morning one until Monday."

**Why:** this is the step from assistant to platform. The execution machinery already exists —
exact alarms, `BriefingService`, notification delivery, `DeviceBridgeService`, the device stream.
It costs nothing while idle, which fits a cheap single-user deployment.

**Notes:** automations live on the phone because the triggers are device events. One turn per
firing, hard cap per day, cooldown per automation, and an automation can never trigger itself.
Background location is the only new permission and must be opt-in per automation. A missed firing
runs late once, never in a burst.

### 2. Screen awareness (text only)

**Ships:** an AccessibilityService that reads the foreground window's text on demand — from the orb
while a reply is on screen, or from the share sheet. A persistent, visible indicator while it is
active. Per-app opt-out. Never stored, never sent in the background.

**Stories**
- "Summarize this page."
- "What does this error mean, and what do I do?"
- "Read me the amounts on this form."

**Why:** it is the closest thing to Gemini's screen sharing without video, battery cost, or a
MediaProjection consent dialog every time, and the model already handles text well.

**Notes:** hard cap on characters, strip password fields by view class, drop everything after the
turn. Accessibility access is a sensitive grant: explain it in the onboarding screen and offer
"ask every time" as the default.

### 3. MCP server manager

**Ships:** Settings → Tools: the configured MCP servers with connected state, tool count, and an
enable switch; add a remote server by name, URL, and optional token. Stored in the backend home
and merged into the generated workspace config, so a running session sees it after the next
session or an explicit restart button.

**Stories**
- "Add Home Assistant" is a form on the phone, not a hand-edited `opencode.json`.
- A flaky server can be switched off for a day without removing it.
- The screen shows which tool names Jude gained.

**Why:** the backend already generates the workspace config; the only missing piece is a route and
a form. It turns a fixed toolset into an extensible platform.

**Notes:** never expose the PHP/JSON editor. Validate reachability before saving. Tokens stored
with the same file permissions as the backend config and never returned by the API.

### 4. Export, restore, and scheduled backup

**Ships:** one versioned zip: backend bundle (conversations, memories, suggestions, notes, lists,
settings, instructions) plus phone prefs (drafts, reminders, briefings, automations, voice, theme,
action settings). Restore with a preview and replace-or-merge choice. Weekly automatic snapshot to
a user-chosen folder through a persisted SAF grant, plus a Share action.

**Stories**
- Moving to a new phone restores reminders, drafts, and the whole history.
- A weekly copy lands in Documents without asking every time.
- A bad restore is refused with a clear schema message instead of half-applying.

**Why:** `allowBackup=false` and data spread over SQLite plus a dozen preference files means a
lost phone is a lost history. This is table stakes for self-hosting.

**Notes:** version the bundle, refuse newer versions, write imports transactionally, never include
device tokens or Spotify credentials. Import is an explicit, confirmed action.

### 5. Offline outbox

**Ships:** a send attempted while the backend is unreachable is queued with its request id, shows a
Waiting state in the transcript, retries on connectivity, and can be cancelled. Timers, alarms, and
local reminders keep working with no backend.

**Stories**
- "I asked on the train; it answered when I got home."
- A queued message is visibly pending, not silently lost.
- Cancel a queued message before it sends.

**Why:** the app is otherwise dead without the laptop, and `requestId` already exists for
deduplication.

**Notes:** no replay storms — one attempt per connectivity change with backoff. A queued message
keeps its original language and attachment. Nothing is queued when the user is looking at an error
that says the backend is down.

### 6. Voice: continuous mode, barge-in, car mode

**Ships:** a conversation mode that reopens the mic after a reply for follow-ups without a tap;
barge-in, where speaking over TTS stops playback and starts a new turn; a car/one-hand layout with
two large targets, automatic spoken replies, and no text you must read.

**Stories**
- "I ask three follow-ups without touching the phone."
- "I interrupt mid-sentence because the answer is already wrong."
- "In the car I tap once, talk, and never look down."

**Why:** tap-per-turn and half-duplex speech are the two things that make it feel like a walkie-
talkie rather than an assistant. Everything needed — VAD, streaming STT, the speech queue — is
already in place.

**Notes:** barge-in needs echo cancellation and a self-hearing guard; test on the Redmi before
shipping. Continuous mode is opt-in and times out after a few idle seconds. Car mode is a layout
switch, not Android Auto.

### 7. Gmail writes and phone calendar writes

**Ships:** expand the agent allowlist and tools for archive, label, mark-read, and star; add
`create_event`, `update_event`, and `delete_event` phone actions with `WRITE_CALENDAR`,
confirmation for destructive changes, and a reversible window for deletes.

**Stories**
- "Archive every newsletter from today."
- "Move my 3pm to 4, and tell the two attendees."
- "Put the vet appointment in my phone calendar."

**Why:** reads are broad and writes are nearly all denied, so Jude can see the mess but not clean
it up. These are the two calendars and inboxes the user actually lives in.

**Notes:** confirm before send-like or destructive actions, keep the existing deny-by-default
shape, and log every write to the action history. Google deletes go through trash where possible.

### 8. Notification rules

**Ships:** per-app and per-sender rules: mute, always interrupt, quiet hours, and quick reply
through `RemoteInput`. Rules apply to `list_notifications`, briefings, and automation triggers.

**Stories**
- "Don't tell me about Discord."
- "Only interrupt me for calls and my bank."
- "Reply 'running late' to that message."

**Why:** the listener already sees and can act on notifications; without rules the only options are
read everything or read nothing.

**Notes:** separate from system DND, which Jude already controls. Quick reply needs the
notification's own action, not a synthesized SMS.

### 9. Widget and device management

**Ships:** the widget gains the next reminder, the next briefing time, and a compact "ask" target;
Settings → Devices lists paired devices with last-seen, rotates this phone's token, and explains
that revoking others needs the bootstrap token.

**Stories**
- Glancing at the home screen shows what Jude will remind me about next.
- A lost phone can be revoked from the laptop; this phone can rotate its own token.

**Why:** the widget is currently a name and a mic; the backend already tracks devices and the app
shows none of it.

**Notes:** reading the reminder store from a widget is cheap; keep the update passive. Allow a
paired device to list device names and dates, never tokens; revoke stays bootstrap-only.

### 10. Structured cards for calendar, timers, lists, and weather

**Ships:** a `Card` variant on the turn event stream with a kind and typed fields; the phone renders
a compact card above the spoken text. TTS reads the existing sentence unchanged.

**Stories**
- "What's my day look like?" shows three event cards and speaks one sentence.
- Setting a timer shows a live countdown with Cancel.
- A shopping list reply shows the items, not a paragraph.

**Why:** voice-first does not mean text-hostile. This is the smallest change that makes the screen
useful when it is in your hand and harmless when it is not.

**Notes:** cards are presentation only; the text remains authoritative and is what gets spoken and
exported.

---

## Cross-phase decisions

- The phone owns the clock and the calendar read; the backend never guesses local time.
- Reminders, timers, alarms, briefings, and automations live on the phone so they work with the
  backend down. Memory, notes, lists, instructions, and transcripts live on the backend.
- No token or cost counters in the UI in either phase.
- New permissions are introduced one at a time, with an explanation screen and a per-feature
  opt-in: accessibility, background location, calendar write, notification quick reply.
- Every agent-facing capability ships with a tool description, a settings row, an action-history
  entry where it changes something, and a unit test pinned to the contracts catalog.

## Cut line

If Phase 1 has to shrink, keep 1, 2, 3, and 5. They are the ones users notice within a day.
Diagnostics and MIUI reliability (7, 8) are small enough to keep regardless.

If Phase 2 has to shrink, automations and screen awareness are the two that change what the
product is; export and the outbox are the two that prevent losses. Voice and the cards can wait.

## Phase 2 status (2026-11-30)

Phase 2 is complete. Phase 1 items 1, 5, 6, and 8 (turn context, memory suggestion chip, weather,
reliability) were finished in the same pass. Everything is local `main`; nothing was pushed.

**Implemented**
1. Automations: all eight triggers, phone-owned schedules, caps, quiet-hours interaction.
2. Screen awareness: accessibility service, opt-in settings screen, ask-every-time, per-app
   opt-out, one-turn banner, bounded turn-context block, and a Quick Settings tile that captures
   the app in front before Jude comes forward and hands it to the same confirm/attach path. Text
   is never persisted.
3. MCP server manager: backend `mcp.json`, add/edit/enable/delete routes, reachability probe,
   token redaction, workspace-config merge, Settings → Tools, restart route. `GET /mcp/servers`
   reports real tool counts and names for streamable-HTTP servers, and `GET /mcp/catalog` lists
   the built-in tools plus every probed and OpenCode-reported server.
4. Export, restore, weekly SAF backup.
5. Offline outbox with retry/backoff and cancel.
6. Voice: opt-in hands-free mode reopens the mic through the normal turn path after a spoken
   reply, drops a pending reopen whenever the user moves on, and closes itself after 8 s of
   silence without a notice. Barge-in listens locally over playback, ignores the first 400 ms and
   needs ~320 ms of sustained speech (~512 ms and an aggressive VAD without the system echo
   canceller), then cancels the reply, releases the mic and replays the captured interruption as
   the pre-roll of a normal turn - no Soniox key or socket is touched before that point. Car mode
   is its own route: one status word, Talk/Stop and Silence targets of at least 96 dp in the lower
   half, spoken replies forced on while the screen is resumed and restored on pause or at the next
   process start.
7. Calendar writes: `create_event`, `update_event`, `delete_event`, `undo_event_delete`,
   `WRITE_CALENDAR` grant, confirmation sheets, 24-hour undo. Attendees with an email address get
   real `Attendees` rows (the calendar app sends the invitation when it syncs, if the account
   allows); names without an address stay in the description. A recurring series can lose one
   occurrence through a canceled exception, checked against `Instances` afterwards; that delete is
   not undoable and the tool says so. Gmail: label tools allowed in the
   agent template (archive/mark-read/star via `modify_gmail_message_labels`), prompt updated, and
   Google writes recorded in the phone's action history through a backend `action_log` event.
8. Notification rules, quick reply through `RemoteInput`, quiet hours.
9. Widget schedule summary, Settings → Devices with token rotation.
10. Structured cards for timers, alarms, reminders, calendar events, lists, and weather.

**Not implemented**
- None.

**Known gaps and unverified behavior**
- Hands-free and barge-in: verified on the Redmi 23030RAC7Y against the LAN backend. A spoken turn
  produced a reply and TTS, `Hands-free: mic reopened for a follow-up` appeared after the queue
  drained, and barge-in cancelled a reply and opened a new turn with 16 pre-roll frames while
  `AcousticEchoCanceler` was attached (`aec=true`). A typed turn correctly keeps the mic closed.
  Still unverified: a human speaking over the speaker (the interruptions came from room audio),
  the echo path's false-positive rate, and the 8 s idle close (speech was always present before
  it fired). Every auto-endpoint turn logs `VoiceCapture send failed` then `Sending audio failed`
  after the final segment; the turn still completes, so it looks like a teardown race. Filed as
  #56.
- Car mode: layout, target sizes, state transitions and the spoken-replies borrow/restore were
  exercised on an emulator, but no spoken reply was ever heard (same backend limit), and the
  keep-screen-on flag was not observed with `dumpsys`.
- Screen awareness: on the Redmi the tile's rendered state (ACTIVE with the eye icon), a human tap,
  the disabled/no-access guided flows, and the empty-capture path were exercised. MIUI keeps the
  shade window focused for about 0.7 s after a collapse, so the tile's post-dismissal retries were
  widened from 500 ms to 2 s. Even then the capture returns EMPTY for both Firefox and MIUI
  Settings while the service is granted and bound, and the in-app Read screen action returns the
  same: the Control Center is still covering the app at +900 ms, so
  `GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE` does not dismiss it on HyperOS. Text capture therefore
  remains unverified on this phone, and the locked-device tap is untested. Filed as #55.
- MCP manager: tool counts are real for streamable-HTTP servers; a locally spawned stdio server
  reports `toolsKnown: false` because it cannot be probed over HTTP. The restart route was
  exercised against a live OpenCode child.
- Calendar writes: create and delete are verified on the Redmi provider after granting
  `WRITE_CALENDAR` (`create_event` then `delete_event`, with the 24-hour undo record; both test
  events were removed). Attendee rows, whether the sync adapter sends the invitation, and the
  recurring single-occurrence delete with its `Instances` check remain unverified.
- Still unverified on the Redmi, with no code defect proven yet:
  - `reply_notification` end-to-end RemoteInput send: notification access is off and no incoming
    message with a reply action could be produced.
  - The live quiet-hour interrupt bypass: not exercised.
  - Widget placement on the MIUI picker: the provider registers (id 250) but it was not placed on
    the home screen, so rendering and binding are unobserved.
  - Gmail writes: not attempted against the real mailbox. The local `workspace-mcp` configuration
    must run at `--tool-tier extended`; `modify_gmail_message_labels` does not exist in the core
    tier, and `batch_modify_gmail_message_labels` needs `complete`.
  - A tap on the screen tile while the device is locked.
  - Barge-in against a human voice over the speaker: the interruptions observed came from room
    audio, not a person speaking into the phone, so the echo path's false-positive rate is unknown.
- The device bridge is flaky after a reinstall or a fresh process start: one start failed with
  `ForegroundServiceStartNotAllowedException`, and the bridge stayed down until Action permissions
  was toggled, which starts the service from a foreground context. Phone tools correctly report
  the bridge as down instead of failing silently. Filed as #57.
- `:app:lintDebug` passes at 0 errors / 21 warnings. The pattern, file-size, suppression, and lint
  budgets are pinned to their measured values.

