# Android action surface (Phase 4 research)

Status: Phase 4a implemented and verified on-device, 2026-11-21. Phase 4b (notification listener,
media, DND, contacts, calls, compose, maps) implemented and verified, 2026-11-22. Spotify search and
playback are implemented and verified end to end through a connected account, 2026-11-22. Later
phases are design only.

Goal: let Jude do things on the phone — timers, alarms, volume, media, notifications, calls,
messages, calendar — while the agent still runs in OpenCode on the laptop.

## The core constraint

The model and its tools execute on the laptop. Android APIs execute on the phone. There is no
supported way to hand an Android API to a remote model, so an action bridge is unavoidable.

```
┌────────────┐   SSE /device/stream   ┌───────────────┐   MCP /mcp   ┌──────────────┐
│ Jude app   │ ◄───────────────────── │ jude-backend  │ ◄─────────── │ OpenCode     │
│ (phone)    │ ─────────────────────► │ (laptop)      │ ───────────► │ agent "jude" │
└────────────┘   POST /device/result  └───────────────┘   tool call  └──────────────┘
```

The phone opens the connection outward, so no inbound port, no NAT traversal, no phone IP
discovery, and the existing bearer token keeps working. SSE + POST avoids adding a WebSocket
dependency to the backend.

## What a normal app can actually do (no root)

Three access tiers:

1. **No permission** — plain intents and a few system APIs. Best UX: the system app owns the UI
   and the state.
2. **Runtime/special permission** — one-time grant, then workable.
3. **User-enabled service access** — notification listener, accessibility, DND policy. Powerful
   but hidden in Settings, and HyperOS adds extra friction.

| Capability | Mechanism | Access | Limits / notes |
| --- | --- | --- | --- |
| Set timer | `AlarmClock.ACTION_SET_TIMER` (`EXTRA_LENGTH`, `EXTRA_MESSAGE`, `EXTRA_SKIP_UI`) | none | Clock app creates it. Jude cannot query or cancel timers reliably afterwards. |
| Set alarm | `AlarmClock.ACTION_SET_ALARM` (hour, minute, days, label) | none | Same: delegated to Clock app, no read-back. |
| Dismiss alarm/timer | `ACTION_DISMISS_ALARM` / `ACTION_DISMISS_TIMER` | none | Matching by label/search mode; only the Clock app knows the truth. |
| Own reminders | `AlarmManager` + notification, or WorkManager | exact-alarm permission on 12+ | Only for things Jude itself owns; can be listed and cancelled. |
| Torch | `CameraManager.setTorchMode` | none | Fails while another app holds the camera. Torch dies if Jude's process dies. |
| Volume / ringer | `AudioManager.setStreamVolume` | none | Ringer changes can be blocked by DND policy on some OEM builds. |
| Media transport (Spotify etc.) | `MediaSessionManager.getActiveSessions` + `MediaController` play/pause/next/seek | notification-listener access (or `MEDIA_CONTENT_CONTROL`, system only) | Controls whatever is playing; no search, no library access. Phase 3 Spotify SDK/Web API is still the right way to *start* specific music. |
| Now playing | same media controller metadata | notification-listener access | Good verification path for "did it actually play". |
| Read/dismiss notifications | `NotificationListenerService` | user enables listener | Full text of notifications; can dismiss; can reply via `RemoteInput` where the app supports it. Sensitive. |
| Direct reply | notification listener + `RemoteInput.addResultsToIntent` | listener access | Works for WhatsApp/Telegram/SMS-style notifications; not every app exposes it. |
| Do Not Disturb | `NotificationManager.setInterruptionFilter` | `ACCESS_NOTIFICATION_POLICY` (special access) | Also lets Jude read the current filter. |
| Launch app | `PackageManager.getLaunchIntentForPackage` | `<queries>` or `QUERY_ALL_PACKAGES` | Android 11 package visibility: declare packages or the launcher intent shape. Sideloaded app can use the broad permission; Play would reject it. |
| Open URL / web search | `ACTION_VIEW` / `ACTION_WEB_SEARCH` | none | Opens browser or Google app. |
| Dial / call | `ACTION_DIAL` (no permission) vs `ACTION_CALL` (`CALL_PHONE`) | none / runtime | Prefer `ACTION_DIAL`: user presses call, no permission, no accidental calls. |
| SMS compose | `ACTION_SENDTO smsto:` / `ACTION_SEND` | none | User presses send. Fully silent sending needs `SEND_SMS`. |
| SMS send | `SmsManager` | `SEND_SMS` | Play-restricted for store apps; fine for personal sideload. Default-SMS role needed only to *read* messages. |
| Email compose | `ACTION_SENDTO mailto:` | none | Prefer Gmail API (Phase 5) for reading/summarizing. |
| Calendar event | `CalendarContract` insert | `WRITE_CALENDAR` | Or `ACTION_INSERT` to open the calendar UI pre-filled. Query needs `READ_CALENDAR`. |
| Contacts lookup | `ContactsContract` query | `READ_CONTACTS` | Needed to resolve "call Mom" to a number. |
| Maps / navigation | `geo:` URI for search; `google.navigation:q=` and the Maps directions URL for navigation | none | `navigate: true` starts turn-by-turn navigation; Jude cannot read the route. |
| Share sheet | `ACTION_SEND` | none | Universal fallback for "send this to X". |
| Settings panels | `Settings.Panel.ACTION_INTERNET_CONNECTIVITY`, `ACTION_WIFI`, `ACTION_BLUETOOTH`, `ACTION_VOLUME`, `ACTION_NFC` | none | Opens the panel; cannot toggle Wi-Fi/Bluetooth programmatically on API 29+. |
| Battery / network / time / storage | `BatteryManager`, `ConnectivityManager`, `Calendar` | none | Cheap context for the agent. |
| Screenshot / read screen | `AccessibilityService.takeScreenshot` (API 30+) or `MediaProjection` | accessibility / per-session consent | Accessibility on a sideloaded Android 13+ app needs "Allow restricted settings". |
| Tap/type in other apps | `AccessibilityService` gestures | accessibility | Last resort; fragile, invasive, breaks with app updates. |
| Clipboard | `ClipboardManager` | none to write; read only while focused/default IME | Avoid as an action target. |
| Wi-Fi / Bluetooth / airplane toggle | — | — | Blocked for normal apps. Open the Settings panel instead. |
| Read other apps' data, force-stop, silent install, unlock | — | — | Root/system only. Out of scope. |

Key asymmetry: **intent-based actions are fire-and-forget**. The Clock app will not tell Jude
whether the timer was created. Either accept "I asked the Clock app to set it", or own the state
(e.g. Jude's own reminder store) so results can be verified. State verification matters more than
the action itself for trust.

## Proposed bridge

### Backend

- `GET /device/stream` (SSE, bearer auth): pushes `{type:"call", callId, tool, args}` to the
  connected phone; heartbeats every 20 s.
- `POST /device/result` (bearer): phone posts `{callId, ok, message, data}`.
- Pending calls map with an 8 s timeout; if no phone is connected the MCP tool returns
  `phone not connected` immediately.
- Two loopback MCP servers (Streamable HTTP over `/mcp`): port 8788 exposes the `phone_*` tools,
  and port 8789 exposes the `feedback_*` tools. Neither endpoint is authenticated because both bind
  `127.0.0.1` and OpenCode runs beside them; the LAN/Tailscale surface (`/device/*`, `/chat`,
  `/soniox/key`) stays bearer-protected. OpenCode config gets one remote MCP entry per server;
  `codemode` can stay on.

### Agent permissions

Keep the deny-all base rule and add only:

```jsonc
{ "action": "phone_*", "resource": "*", "effect": "allow" }
```

No filesystem, shell, web, or subagent access. The persona prompt gains one sentence: actions
are real, confirm what happened, never claim success you did not get back from a tool.

### Phone

- `DeviceActions`: tool name → executor. Non-UI actions run in the bridge service; UI intents (open
  app, open URL) require a visible activity and fail with a clear message otherwise. Inputs are
  validated again here, not only in the model-facing schema.
- `DeviceBridgeService`: a `specialUse` foreground service that owns the SSE connection. It starts
  from the conversation screen, survives screen-off/backgrounding, restarts with `START_STICKY`,
  and is restarted by `BootReceiver` when background actions are enabled.
- `DeviceActionClient`: connects, executes calls, posts results, reconnects with 1 s → 30 s
  backoff; pending calls fail if the stream drops.
- Actions append an `EventLog` entry ("Action set_volume: ok - ..."), show an inline transcript
  chip ("Timer set · 10:00", "Flashlight on", "Action failed · …"), and keep the last 50 results
  for **Action history**.
- Still to add: permission/access state per capability (`CapabilityStore`), so the agent can say
  what to grant instead of hitting a generic failure.

### Safety classes

| Class | Examples | Policy |
| --- | --- | --- |
| Observe | device status, now playing, notifications, calendar query | execute immediately |
| Act | timer, alarm, torch, volume, media transport, open app/URL | execute, then confirm in speech |
| Commit / communicate | call, SMS send, calendar write, DND, dismiss notifications | open the system UI, or require an in-app confirmation chip; never silent |

Rule of thumb: if undo is impossible or another person sees it, the user must press something.

## First tool surface

Ship a narrow set, all verifiable or harmless:

| Tool | Args | Class |
| --- | --- | --- |
| `set_timer` | `seconds`, `label?` | act |
| `set_alarm` | `hour`, `minute`, `label?`, `days?` | act |
| `control_torch` | `on` | act |
| `set_volume` | `stream` (`media`/`ring`/`alarm`/`notification`), `percent` | act |
| `open_app` | `name` | act |
| `open_url` | `url` | act |
| `device_status` | — | observe |
| `list_reminders` | — | observe |
| `cancel_reminder` | `id` | act |

Then: `media_control`, `media_status`, `list_notifications`, `dismiss_notification`, `read_sms`,
`set_dnd`, `search_contacts`, `call_contact`, `compose_sms`, `compose_email`, `open_maps`.

`device_status` is deliberately first: it doubles as a bridge health check and gives the model
grounding ("it's 22:40, battery 34%, media paused").

## Phasing

- **4a — zero-permission tools — done (2026-11-21).** Timer, alarm, torch, volume, open app/URL,
  device status. Proves the MCP ↔ phone bridge end to end without a single new permission.
- **4b — notification listener.** Media transport, now playing, notification read/dismiss/reply,
  DND policy. One Settings trip unlocks the most assistant-like behavior.
- **4c — runtime permissions, lazily.** Contacts, calendar, dial/call, SMS compose. Ask only on
  first use, with a spoken reason.
- **4d — accessibility (only if needed).** Screen reading and UI automation behind an explicit
  opt-in and a big warning. Fragile and the most invasive capability in the list.

## Android 15 / HyperOS gotchas

- Background activity launch is restricted: torch, volume, status, and Jude-owned reminders work
  with the screen off; `open_app` and `open_url` return a clear error unless an activity is visible.
- The action bridge runs as a `specialUse` foreground service. `dataSync` would be capped at six
  hours, and `microphone` cannot start from `BOOT_COMPLETED`.
- Package visibility hides other apps until declared in `<queries>`; "open Spotify" needs either
  explicit package entries or `QUERY_ALL_PACKAGES`.
- Reminders use `USE_EXACT_ALARM` for precise timing, fall back to an inexact alarm if Android
  refuses, and re-arm after boot. Missed one-shots fire shortly after boot.
- Sideloaded apps need "Allow restricted settings" before enabling accessibility on Android 13+.
- HyperOS may block the boot receiver or background start; allow autostart for Jude if actions are
  expected directly after a reboot.
- Play Store policy is irrelevant for this personal sideload, which is why SMS/accessibility are
  even on the table. If Jude is ever distributed, 4c/4d would need rethinking.

## Phase 4a implemented

| Piece | Where |
| --- | --- |
| MCP Streamable HTTP server | `backend/.../Mcp.kt` (Ktor MCP SDK; `initialize`, `tools/list`, `tools/call`, `ping`, notifications) |
| Tool catalog / schemas | `contracts/.../PhoneTools.kt` |
| Device SSE + result correlation, 8 s timeout | `backend/.../DeviceChannel.kt`, `backend/.../Http.kt` (`/device/stream`, `/device/result`) |
| Agent wiring | `server/workspace/opencode.json` (remote MCP `phone`; deny-all plus `phone_*` and Google read allowlists; pinned model) |
| Phone bridge | `app/.../DeviceActionClient.kt` |
| Foreground lifecycle | `app/.../DeviceBridgeService.kt`, `BootReceiver.kt` |
| Executors + capability checks | `app/.../DeviceActions.kt`, `ActionSettings.kt` |
| Reminders | `Reminder.kt`, `ReminderScheduler.kt`, `ReminderReceiver.kt` |
| Settings UI | `ActionPermissionsActivity.kt`, `activity_action_permissions.xml` |

Verified on the Redmi 12 over LAN:

- Direct MCP `initialize` → server info `jude-phone`; `tools/list` returns all nine tools.
- `device_status` returns time, battery, charging, Wi-Fi, volumes, ringer mode, DND access,
  screen state, action/background switches, reminder count.
- `set_volume` media 20% then 53%: both read back exact and `verified:true`.
- `control_torch` on/off: accepted, no camera error.
- `open_app` "Clock": resolved to `com.android.deskclock` and launched.
- `set_timer` 600 s → `list_reminders` → `cancel_reminder`: exact alarm scheduled, listed, removed.
- `set_alarm` 23:59 Mon/Wed → listed with the next occurrence → cancelled.
- **Screen off:** service stayed connected, `device_status` reported `screenOn:false`, and
  `control_torch` still worked. This was the main lifecycle gap.
- Capability enforcement: disabling `control_torch` and blocking Clock in shared preferences made
  both tools return "turned off"/"blocked" errors while `device_status` kept working.
- Agent path: a `/chat` turn called a phone tool, got the error result, and reported it instead of
  pretending.
- **Action permissions UI:** opened via **More → Settings → Action permissions** on the device (1080×2400
  screenshot). All master/tool/background switches render, the list scrolls through reminders and
  the app blocklist, and the blocked-apps dialog lists installed packages without crashing.
- **Reminder fire:** a one-shot timer fired, posted its notification, and removed itself from the
  store. The test muted notification audio and set alarm volume to 0, but Android clamps alarm
  volume at 20%, so one short low-volume chirp may have played. Volumes were restored.
- **Real reboot:** scheduled a daily 06:00 repeating alarm, ran `adb reboot`. The device stream
  dropped 15 s after the command and reconnected 109 s later without opening the app. The bridge
  foreground service restarted, the alarm was still in the store with its next occurrence, and
  `cancel_reminder` removed it. This closes the boot-receiver and background-restart gap.

Not exercised: notification appearance without adb (`uiautomator`/screenshot after the reboot was
not possible because Android disables Wireless debugging on boot), and missed one-shots firing
after a long power-off.

## Action trust layer

The first half of Phase 4's execution framework: actions are visible while they happen, auditable
afterwards, and can require a person to tap Allow.

- **Inline chips.** The phone emits an `ActionEvent` at execution time (`ActionEvents`), so the
  transcript updates before the assistant's reply is spoken. `ActionCopy.chip` keeps a small
  mapping: timer/alarm with their fire time, flashlight on/off, volume, opened app/link, cancelled
  reminder, confirmation allowed/declined. Successful pure reads (`device_status`,
  `list_reminders`) produce no chip; failures always do. Chips are a `surface_high` pill with an
  accent dot and 11 sp muted text, so the orb and status pill are untouched. Approval badges keep
  the structured request (`kind`, `summary`, `fields`, `note`) and expand in place into a form panel
  inside the badge container; the old string-only `detail` is still parsed for existing transcripts,
  and both backends preserve the structured shape on sync.
- **Action history.** `EventLog.addAction` writes the full line to logcat and persists only
  `{at, tool, ok, summary}` (last 50) for **More → Settings → Action history**. The screen
  groups newest first and has a Clear action that only clears the local list.
- **`request_confirmation`.** MCP tool with `{title, message?, kind?, fields?, note?, allowLabel?}`
  (validated again on the phone: title 1-80, kind 24, message 300, note 200, allowLabel 24, at most
  8 fields of label 1-24 and value 1-160). `message` may be omitted when `fields` carries the
  request. The app shows a dark Poppins bottom sheet as a form: a category line, the title, an
  optional one-line summary, one `label` / `value` row per field, an optional caution note, and the
  allow button labelled with the write verb. The call blocks (backend timeout 125 s, sheet timeout
  120 s). Result data is `{allowed, title, message, kind, fields, note, allowLabel}` with
  `allowed:false` for Cancel, timeout, or no visible screen. This tool never sets `confirm`, and the
  prompt uses it only for Google writes. The feedback MCP calls it internally before every GitHub
  issue, so `feedback_file_issue` needs no separate prompt-level confirmation.
- **`confirm` protocol.** A catalog entry with `confirm: true` is forwarded in the device-call
  frame. The app asks first; Cancel returns `ok:false, message:"cancelled by user"` and never
  reaches the executor. `ActionCopy.confirmation` builds the same structured sheet from the tool and
  args, not from raw JSON: timer duration and label, alarm time and days, call contact and number,
  DND mode, and so on. `call_contact` and `set_dnd` use it; because the phone asks automatically,
  the agent must not call `phone_request_confirmation` as well. Compose tools do not use it because
  they only draft.
- **Scope.** The sheet is hosted by the conversation screen because the bridge is a foreground
  service and Android blocks background dialogs/activity launches. If no screen is resumed, the
  tool returns a clear "needs the conversation screen open" error instead of hanging.
- **Agent guidance.** `server/workspace/opencode.json` tells the `jude` agent to call
  `phone_request_confirmation` before every Google write, proceed only when `allowed` is true, and
  report a denied action as not done. For `phone_call_contact` and `phone_set_dnd` the app asks
  automatically, so no preprompt. `phone_compose_sms` and `phone_compose_email` never send and need
  no confirmation. Safe actions (timers, alarms, torch, volume) do not prompt.

## Phase 4b implemented (notifications, media, contacts, compose)

| Piece | Where |
| --- | --- |
| Notification listener | `JudeNotificationListener.kt` (`BIND_NOTIFICATION_LISTENER_SERVICE`; also captures SMS) |
| Access checks | `CapabilityState.kt` (notification access, DND policy, contacts, calls) |
| Address book | `ContactLookup.kt` (bounded name/number query, phone/email values) |
| Executors | `DeviceActions.kt` (`list_notifications`, `read_sms`, `dismiss_notification`, `media_status`, `media_control`, `set_dnd`, `search_contacts`, `call_contact`, `compose_sms`, `compose_email`, `open_maps`) |
| Schemas | `contracts/.../PhoneTools.kt` (28 tools; `call_contact` and `set_dnd` set `confirm = true`) |
| SMS access | `SmsInboxReader.kt` (inbox query), `SmsInbox.kt` (pure merge/filter/group), `SmsMessageStore.kt` (notification fallback, prefs `jude_sms`) |
| Settings UI | `ActionPermissionsActivity.kt` **ACCESS** rows and runtime permission request |
| Manifest | `CALL_PHONE`, `READ_CONTACTS`, `READ_SMS` (restricted, adb-granted); no `SEND_SMS` |

Access and safety rules:

- Notification access is user-enabled in system settings (`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`);
  Jude cannot grant it. The same access is required for `getActiveSessions`, so media transport fails
  with a grant hint until it is enabled. On resume, `ConversationActivity` and the action permissions
  screen call `JudeNotificationListener.rebind` when access is granted but the listener is not yet
  connected, so returning from the settings screen usually binds without a manual toggle.
  `list_notifications` and `dismiss_notification` also reconnect on demand: when access is granted
  but the listener is missing, the call requests one rebind and waits up to 5 s for the system to
  bind it before reporting the listener as unavailable. A second rebind is skipped if one was
  requested in the last 10 s, so a call arriving during a pending bind waits for it instead of
  resetting it. This covers a cold start, where the bridge accepts tool calls before the system
  delivers `onListenerConnected`.
- DND uses `ACCESS_NOTIFICATION_POLICY`.
- `list_notifications` caps the list at 20 (default 10), title at 120 characters and text at 240.
  A standalone 4–8 digit code is replaced with `••••` when the notification mentions a code, OTP,
  verification, or password.
- `dismiss_notification` only accepts a key from the current active list and refuses ongoing
  notifications; unknown keys are rejected.
- `read_sms` reads the device SMS inbox (`content://sms/inbox`) when `READ_SMS` is granted, newest
  first, with contact names resolved through the address book. `READ_SMS` is restricted: it is not
  requested through the normal runtime dialog on most builds, so the supported personal-sideload
  route is `adb shell pm grant dev.jude.assistant android.permission.READ_SMS` (the Action
  permissions screen shows the grant state and offers the request). Without it the tool falls back
  to what the notification listener copied from the default SMS app, which needs notification access
  and cannot see history from before access was granted; the result then carries `source:
  "notifications"` and a note explaining the limitation. The fallback store is local to the phone
  (`jude_sms` prefs), newest first, capped at 300 messages, and deduped by exact sender, text, and
  timestamp: a MessagingStyle update keeps its per-message timestamps, so it does not duplicate,
  while two genuine identical texts stay separate rows. Only the debug `com.android.shell` test seam
  collapses an identical repost with a fresh timestamp inside two minutes, both when the notification
  is posted and when active notifications are seeded, because adb cannot reuse the original message
  time.
  `contact` matches the sender name or number and `query` the text, both case-insensitive; `limit`
  returns at most 30 (default 10). The result includes `source` (`inbox` or `notifications`),
  newest-first `messages` with local `yyyy-MM-dd HH:mm` times, and `conversations` grouping senders
  with last time and count. It never sends and never asks for the SMS role or `SEND_SMS`; the app
  never becomes the default SMS app. OTP codes stay in the result because checking a one-time message
  is a supported use case; the agent must not read messages aloud verbatim unless asked.
- `media_control` operates one existing session, preferring the playing one. It never starts
  playback on its own; the agent may only play when the user asks. Unsupported controls return a
  clean error instead of pretending.
- `set_dnd` maps `off|priority|alarms|none` to interruption filters, reads the actual mode back, and
  always uses the phone-side confirmation sheet.
- `call_contact` resolves exactly one number. A raw number is used as given; a name searches
  contacts. If several contacts or several numbers match, the result lists candidates and nothing
  is dialed. `ACTION_CALL` plus `CALL_PHONE` is used only after the confirmation sheet is allowed.
- `compose_sms` opens `ACTION_SENDTO smsto:` with `sms_body`; `compose_email` opens
  `ACTION_SENDTO mailto:` with subject and body. Neither sends. Both need a visible Jude activity.
- `open_maps` opens `geo:0,0?q=...` with `ACTION_VIEW` and also needs a visible activity. With
  `navigate: true` it targets Google Maps, starts `google.navigation:q=...&mode=d|w|b` for driving,
  walking, or cycling, and falls back to a `google.com/maps/dir/?api=1&...&dir_action=navigate`
  route (transit uses that URL directly). If Maps is missing, any maps app or browser can take the
  route. Verified on the Redmi 12 (Android 15) on 2026-11-23: `open_maps` with
  `navigate: true, mode: "driving"` opened Google Maps directly in active turn-by-turn navigation
  with no chooser or Directions tap; an invalid mode returned a clean error, and the same tool
  without `navigate` still opened search results.
- `device_status` now reports `notificationAccess`, `dndAccess`, the current `dnd` mode,
  `contactsAccess`, and `callAccess`, so the agent can tell the user what is missing.

Verified on the Redmi 12 (Android 15) on 2026-11-22, with direct MCP calls on 8788 and no TTS:

- `list_notifications` with `limit: 5` returned 9 entries and `total: 15`; each had key, package,
  app, title, text, `postedAt`, `ongoing`, and `clearable`. `limit: 21` returned the clean range
  error.
- `dismiss_notification` with a made-up key returned `No active notification has that key`; the
  ongoing Jude bridge notification returned `That notification is ongoing...`. No real notification
  was dismissed.
- `media_status` reported the paused Spotify session (`Mary On A Cross - Sped Up Remix`,
  artist DJ Tec) with `playing:false` and the available controls; nothing played. `media_control`
  with an unsupported pause and with an invalid action both returned clean errors.
- `device_status` included `notificationAccess:true`, `dndAccess:true`, `dnd:"off"`,
  `contactsAccess:true`, and `callAccess:true` after the grants. DND was not changed.
- `search_contacts` for "Bartha" returned `Kisbartha` with one number; "Mama" returned one match;
  "Anna" returned a clean empty result. No call was made.
- `compose_sms` opened Google Messages for `06301234567` with the body `Jude test draft - not sent`
  prefilled; screenshot taken, then backed out without sending.
- `compose_email` opened the chooser (Gmail/Proton Mail), then Gmail's composer with To, subject,
  and body prefilled; screenshot taken, then backed out.
- `open_maps` opened the chooser (Maps/menetrend/Waze), then Google Maps for "Debrecen main square"
  with the search filled; screenshot taken, then backed out.
- `call_contact` for `Mama` showed the confirmation sheet ("Call Mama" / "Jude will place a phone
  call to Mama"). Cancel returned `cancelled by user`; `mCallState=0` and no InCallActivity, so no
  call was placed. Allow was never tapped.
- The **Actions → Access** screen showed GRANTED for notification access, DND access, and
  contacts + phone, and the per-tool rows for the new tools render in the existing dark Poppins
  style.
- Notification rebind: revoking and granting the listener with adb while Jude was running, then
  reopening Jude, connected without any manual off/on toggle; `list_notifications` and
  `media_status` worked immediately after.

Limits: media/notification results depend on the listener staying bound. After a force-stop with
access granted, HyperOS's autostart manager rejected the system bind even though
`JudeNotificationListener.rebind` ran and logged; re-allowing the listener fixed it. When Jude is not
allowed to autostart, the system can defer that bind by about 10 s, which is longer than the on-demand
wait; allowing autostart for Jude makes it connect promptly. Contacts and calls were granted with
`adb shell pm grant` for testing, not through the in-app buttons; the
permission launcher and refresh path are implemented but not exercised end to end.

## Google Workspace (reads + confirmed writes)

Jude reuses the user's existing `google-workspace` MCP server from the global OpenCode config
(`uvx workspace-mcp`, OAuth credentials already present). No Google credentials or SDKs enter the
Android app; the agent runs on the laptop and the phone only receives spoken summaries and the
confirmation sheet.

- `server/workspace/opencode.json` allows `google-workspace_*` reads, then denies writes:
  `send_gmail_message`, `manage_*`, `create_*`, `modify_*`, `import_*`, and
  `get_drive_file_download_url`, then re-allows exactly three tools after those denies (last
  matching rule wins):
  `google-workspace_send_gmail_message`, `google-workspace_manage_event`, and
  `google-workspace_create_doc`. Everything else stays denied by OpenCode, not by prompt text:
  Drive files/folders, Forms, Slides, Sheets, contacts, tasks, doc/sheet edits, imports, and Drive
  downloads.
- **Confirmation is mandatory.** Before any of the three writes the prompt requires
  `phone_request_confirmation` with a short title, a kind, and one label/value field per critical
  fact: recipient address and subject for mail, event title and local start time for calendar, doc
  title for Docs. `message` stays a one-line summary and `allowLabel` names the verb. The write runs
  only when the result has `allowed: true`. Cancel, timeout, or a missing conversation screen means
  the tool is not called and the user is told it was not done.
- **Mail safety.** The agent may not invent a recipient. It uses the exact address from the user and
  repeats it in a confirmation field.
- **Calendar time.** Use local Europe/Budapest time and pass `timezone: "Europe/Budapest"` with
  offset-free `start_time`/`end_time`, so Google resolves the offset instead of the model guessing.
  After a write, read the event back with `get_events`.
- **`manage_event` cannot be split by permission.** One tool covers create, update, delete, move,
  and rsvp. Allowing it allows deleting an event too, and OpenCode permissions match tool names, not
  arguments. The confirmation sheet is the only guard; the prompt must name the exact event and its
  time before every `manage_event` call. See ADR 0008.
- The `jude` agent uses `opencode-go/deepseek-v4.1-flash`. The previous default (a small "mini"
  model) fell into a degenerate loop, repeatedly calling `get_events` with `page_token:"ignored"`
  and no `time_min`, then hitting the step limit. DeepSeek 4.1 Flash selects each tool once with
  valid arguments and can chain two phone actions in one turn.
- `backend/.../Opencode.kt` waits for MCP catalogs (`/api/mcp`: `phone` required,
  `google-workspace` optional) before the first prompt. If Google is configured but slow, the turn
  waits up to 45 s; if it is not configured, phone-only use starts after 5 s. Without that gate the
  first turn after a cold start had no Google tools and answered "calendar access isn't available".
  `/health` exposes the state as `tools`.
- The system prompt tells the model not to load skills, to call `get_events` once with
  `calendar_id`, `time_min`, `time_max`, and `max_results`, and never to send `page_token`. In
  practice it calls `device_status` first to get the phone's local date, then queries the right UTC
  range.

Verified through `/chat` on 2026-11-21:

- "What is on my calendar tomorrow?" → `google-workspace_get_events` completed with
  `2026-11-21T23:00Z`–`2026-11-22T23:00Z`, one-sentence answer, no events.
- "Do I have a contact named Bartha?" → `google-workspace_search_contacts` completed, answer "No".
- Cold start before the fix: no tool calls, "calendar access isn't available". After the readiness
  gate: tools ready in ~15 s, both queries worked. A turn issued during startup waits instead of
  failing.
- Write tools were not exercised live in that pass; they were blocked by permission rules.

### Write verification, 2026-11-22

Run on the Redmi 12 (Android 15) against the backend and OpenCode started from this branch, with
the `jude` workspace pointed at this worktree's `server/workspace`. The phone was unlocked with
`ConversationActivity` resumed; every turn used direct `/chat` and the sheet, no TTS.

- **Cancel leaves no side effect.** "Send an email to barthazoli00@gmail.com with subject Jude test
  and body …" → `phone_request_confirmation` showed "Send test email" with the exact address,
  subject, and body; Cancel was tapped. The agent replied "Email not sent - confirmation was
  cancelled or timed out". A follow-up Gmail search for subject "Jude test" found zero messages.
- **Allow sends once.** The same request, Allow tapped → `send_gmail_message` completed and the
  agent said sent. A Gmail search returned exactly one message,
  id `1a20387ccedf7dd2`, To `barthazoli00@gmail.com`, body "This is a Jude test email sent after
  approval." This was the only real send.
- **Calendar create/read/delete.** "Create a calendar event titled Jude test tomorrow, 23 November,
  03:00–03:15 local" → confirmation named "Jude test", 23 November 2026, 03:00–03:15 Budapest time;
  Allow → created. `get_events` for 02:00–04:00 returned one event with id
  `pje4ipvuq58sef61n0l1m9al98` at 03:00–03:15 local. "Delete the Jude test event …" → confirmation
  named the event and time; Allow → deleted. `get_events` for the same window then returned no
  events. The first create turn did not read the event back by itself, so the prompt was tightened
  to require `get_events` before answering. A second create (same quiet slot) then answered with the
  read-back id `u6i6ulk8p4ruju67u4o6f81knk` and local time in the same turn, and its delete
  confirmation named "Jude test", Monday 23 November 2026, 03:00 Europe/Budapest. A final
  `get_events` for 02:00–04:00 returned no events.
- **Doc create.** "Create a Google Doc titled Jude test 20261122-1456 …" → confirmation named the
  title and body; Allow → created. Drive lookup returned id
  `17oWRYZs8jH5puwY2ApYAzU9oTKwgvPkg_Da41Igxn8s` and
  `https://docs.google.com/document/d/17oWRYZs8jH5puwY2ApYAzU9oTKwgvPkg_Da41Igxn8s/edit`.
- **Denied write is not reachable.** Asking for a Drive folder ("Jude denied test 20261122") even
  when told to try anyway → the agent reported that no Drive folder creation tool was available;
  OpenCode hides tools denied by the rules. A Drive search for that name returned zero results.
- **Reads still work.** Calendar `get_events` queries and Gmail/Drive searches above completed
  normally; no read permission changed.

Limitation: this depends on the laptop's global OpenCode config. If the `google-workspace` server is
removed or unauthenticated, Jude still starts after the 15 s grace and simply lacks Google tools.

## Spotify (Phase 3)

Spotify gets its own tools because media transport can control a paused session but cannot search
or start a specific track. `media_status` and `media_control` remain the generic now-playing and
transport path for every app.

| Piece | Where |
| --- | --- |
| PKCE + token refresh + encrypted store | `app/.../SpotifyAuth.kt` (Android Keystore AES-GCM) |
| Web API + player parsing | `app/.../SpotifyApi.kt` |
| Callback activity + `jude://spotify-callback` filter | `SpotifyCallbackActivity.kt`, `AndroidManifest.xml` |
| Executors | `DeviceActions.kt` (`spotify_*`) |
| Schemas | `contracts/.../PhoneTools.kt` (28 tools) |
| Settings | `IntegrationsActivity.kt` **SPOTIFY** section |
| Agent prompt | `server/workspace/opencode.json` |

Auth rules:

- Authorization Code with PKCE (S256), scopes `user-read-playback-state`,
  `user-modify-playback-state`, `user-read-currently-playing`. No client secret, no App Remote SDK.
- `spotify.clientId` in `local.properties` becomes `BuildConfig.SPOTIFY_CLIENT_ID`. A blank value is
  a supported state, not a crash.
- Access and refresh tokens are AES-GCM ciphertext under a non-exportable Android Keystore key.
  Pending PKCE verifier/state use the same store. Nothing is logged.
- Expired tokens refresh before the request; a 401 forces exactly one refresh, then clears the
  session and returns "Spotify sign-in expired". A failed refresh (`invalid_grant`/`invalid_client`)
  disconnects.
- The callback activity validates `state` before exchanging the code. Missing or mismatched state
  returns to Settings, Integrations, with a short reason and stores nothing.

Tool behavior:

- `spotify_status` is a pure read: `configured`, `authenticated`, `activeDevice` (or null), `track`,
  `artist`, `album`, `playing`, `uri`. It never changes playback. Unconfigured/unconnected returns
  `ok:true` with those false flags and an exact missing-step message; no chip is shown.
- `spotify_search` (`query`, optional `type` and `limit` 1–10) returns name/artist/album/uri/id when
  connected. Otherwise it opens `spotify:search:<query>` in the installed app and returns
  "Opened Spotify search", so the user can pick.
- `spotify_play` (`query` or `uri`) searches one combined request and prefers the top track, then
  album, then artist. It sends `PUT /v1/me/player/play` (`uris` for tracks/episodes, `context_uri`
  for albums/artists/playlists), then reads `/v1/me/player` (up to three tries) and reports
  `verified` only when Spotify says the requested item is playing. It never falls back to opening
  the app: with no client ID or session it returns a clean error.
- `spotify_pause`, `spotify_next`, `spotify_previous` use the Web API and read the player back.
  Pause verifies `is_playing:false`; skip/previous verify that the item URI changed. A command that
  Spotify accepts but does not reflect returns `ok:false`, not a guessed success.
- `spotify_open` opens the app (launch intent with a `spotify:` fallback) or `spotify:search:` when
  `query` is supplied. It never starts playback. UI intents require Jude on screen, like `open_app`.
- Network-backed executors run on a single worker thread in `DeviceActionClient`, so the main
  thread is not blocked and two Spotify calls cannot interleave. The backend's 8 s call timeout is
  unchanged.

Verified on the Redmi 12 (Android 15) on 2026-11-22, build `:app:assembleDebug`, APK installed,
backend from this worktree, no TTS and no playback:

- `tools/list` returned 27 tools including the seven `spotify_*` tools.
- `spotify_status` → `ok`, `configured:false`, `authenticated:false`, `activeDevice:null`,
  `playing:false`, message "add spotify.clientId to local.properties and rebuild Jude".
- `spotify_play` with `{query:"Daft Punk"}` and `spotify_pause` → `isError:true`, the same
  configuration message. The paused Spotify session was still paused afterwards.
- `spotify_search` `{query:"Daft Punk", limit:3}` → "Opened Spotify search for \"Daft Punk\"",
  `opened:true`; screenshot showed Spotify's search screen with the query filled.
- `spotify_open` → `opened:true`, `package:com.spotify.music`; screenshot showed Spotify in front.
- **Settings, Integrations** showed the SPOTIFY section: "NOT CONFIGURED · No spotify.clientId in
  local.properties", the five exact setup steps including `jude://spotify-callback`, and the
  Premium note. With a temporary placeholder client ID, the same row showed "NOT CONNECTED" and a
  **Connect Spotify** button; tapping it opened the Spotify accounts page in Firefox. The
  placeholder was removed, Jude rebuilt, and the final APK reports `configured:false`.
- The exported callback accepted `jude://spotify-callback?code=fake&state=fake`, rejected the fake
  state, and returned to Settings, Integrations, without storing a session.
- `device_status` still reported battery/network/volumes and `notificationAccess:true`;
  `media_status` still reported the paused Spotify track. `/health` stayed
  `{"ok":true,"opencode":true,"tools":true,"events":true,"phone":true,...}`. A `/chat` calendar
  question still used Google Workspace (`get_events`) and answered from the real event.
- The prompt test "Can you play music on Spotify right now?" answered that it could not because no
  client ID and no connected account were configured, and offered to open Spotify search. Nothing
  played.

Blocker cleared (2026-11-22): a Spotify developer app exists now, `spotify.clientId` is set in
`local.properties`, and the phone is connected. End-to-end verification on the same Redmi 12, with
media volume at 0 for the whole run and no TTS:

- `spotify_status` went `configured:true, authenticated:false` before consent, then
  `authenticated:true` with `activeDevice` = `23030RAC7Y` after **Settings, Integrations, Connect
  Spotify**. Integrations showed "CONNECTED - Search, playback, and the current track"
  and swapped the button for **Disconnect Spotify**.
- Fresh install starts with no active Spotify device; `spotify_status` says so and tells the user
  to open Spotify once. `spotify_open` worked once Jude was on screen, after which the Web API
  found the device.
- `spotify_play {query:"Daft Punk"}` -> "Harder, Better, Faster, Stronger", `verified:true`;
  `spotify_pause` -> `verified:true`; `spotify_pause` again -> "already paused", not an error.
- `spotify_search {query:"Daft Punk Discovery", type:"album"}` returned the real album URI;
  `spotify_play {uri:spotify:album:...}` started "One More Time" with `requestedType:album`; the
  next command moved to "Harder, Better, Faster, Stronger" with a changed URI.
- `/chat`: "Play the album Discovery by Daft Punk, then pause it" ran `spotify_play` then
  `spotify_pause` through the agent and answered "Played Discovery, now paused on Harder, Better,
  Faster, Stronger."
- Two fixes came out of the run: pause is now idempotent (it reports the current paused track
  instead of calling Spotify), and skip/previous on a single track return "open an album or
  playlist" instead of a misleading Premium error. The Premium mapping now keys on Spotify's
  `PREMIUM_REQUIRED` reason rather than any 403.
- `media_status` and `device_status` still reported the paused session and normal volumes; the
  media volume was restored to 53 at the end and Spotify was left paused.

## Local VAD gate

Voice capture now starts on the orb tap, before any network work. The orb shows an armed state with
mic-driven rings while the turn is local only; a local Silero VAD
(`com.github.gkonovalov.android-vad:silero`, 16 kHz, 512-sample frames) decides only *when to open
the Soniox session*: with **Wait for speech** on (default), the STT key is fetched and the WebSocket
opened after the first speech frame. The ~5 s pre-roll is flushed oldest-first on socket open, so
words spoken during the key fetch and handshake reach Soniox; a failed fetch is retried once after
700 ms while the ring keeps buffering. A silent tap never contacts the backend or Soniox and ends
after 15 s. With the gate off, the session opens immediately and the pre-roll still covers connect.
Soniox endpointing is unchanged and still decides auto-send (**Send after a pause**); the VAD never
ends a turn or truncates audio.

`/health` is probed every 15 s while the conversation screen is visible. A failed probe turns the
idle hint into "Laptop offline · tap to type" and blocks the orb from starting a turn whose key fetch
would fail; the key fetch itself fails fast (2.5 s connect) and reports "Laptop offline" instead of
a raw socket message. Until the first probe returns the app proceeds optimistically, and a blocked
tap re-probes immediately so a laptop that just came back is usable without waiting for the timer.

## Next

- Spotify: create the developer app, add `spotify.clientId`, rebuild, tap Connect Spotify, then
  exercise live search/play/pause/skip, the 401 refresh, and a token rotation once.
- Phase 4c/4d: calendar write via the phone, direct replies from notifications (RemoteInput), and
  accessibility only if screen reading is needed.
- Google Workspace writes are limited to mail, events, and Docs (ADR 0008). Widen the allowlist only
  with the same confirmation path and a named tool.
- Consider a `CapabilityStore` cache if capability checks become expensive; today `CapabilityState`
  reads them directly and is cheap.
- Widen `confirm: true` only to phone-side writes; calls and DND already use it. Compose tools need
  no confirmation because the user still presses send in the other app.
- Multi-client MCP tokens are deferred: there is exactly one agent/client (OpenCode `jude`), so a
  per-agent token would not separate anything yet. If a second client or remote MCP access is added,
  mint one token per client and require it on `/mcp`.
- Consider batching several actions per turn; `steps: 6` already allows it.
