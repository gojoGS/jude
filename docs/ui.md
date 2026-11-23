# Jude UI

The app is a voice-first product surface, not a diagnostics harness. Anything that exists to test
audio or networking lives behind **More → Developer tests** or **More → Phase 0 diagnostics**.

## Layout

```
┌────────────────────────────────────┐
│ ● Jude                    (more)   │  brand dot + wordmark, 44 dp circular menu
│   PERSONAL ASSISTANT               │
├────────────────────────────────────┤
│                                    │
│              (empty state)         │  time-aware greeting only when no messages
│         Good evening.              │
│      Tap the orb, or type...       │
│                                    │
│                  ┌───────────────┐ │  user: gradient bubble, right aligned
│                  │ Hello, Jude…  │ │
│                  └───────────────┘ │
│ ┌───────────────────────┐          │  assistant: dark surface bubble, left aligned
│ │ Hello! Loud and clear │          │
│ └───────────────────────┘          │
│            ● Speaking              │  status pill (sending/thinking/tool/speaking)
│                                    │
│        (stop)  ( orb )  ( new )    │  112 dp orb, flanking 44 dp actions
│              Tap to speak          │
│  [ Message Jude             (mic)] │  rounded composer + dictate
│                            (send)  │  48 dp gradient send button
└────────────────────────────────────┘
```

A bottom sheet holds session actions: new conversation, developer tests, Phase 0 diagnostics.

## Visual system

| Token | Value | Use |
| --- | --- | --- |
| `bg` | `#07070B` | screen background with a soft top radial glow |
| `surface` | `#14141B` | assistant bubbles, sheet |
| `surface_high` | `#1D1D27` | status pill, icon buttons |
| `stroke` | `#262635` | 1 dp bubble/button outlines |
| `text_primary` | `#F4F4F8` | titles, assistant text |
| `text_secondary` | `#9C9CAB` | subtitles, partial transcript |
| `text_muted` | `#6C6C7A` | hints |
| `accent_start` → `accent_end` | `#7C5CFF` → `#4EA1FF` | orb core, user bubble, brand dot, status dot |
| `danger` | `#FF6B6B` | error hint |

- Type: **Poppins** (bundled static 400/500/600/700), title 26 sp bold, greeting 23 sp bold,
  body 15 sp, metadata 13 sp, uppercase subtitle 10 sp with tracking.
- Corners: 22 dp bubbles with a 7 dp "tail" corner toward the speaker; 26 dp sheet top;
  100 dp pills.
- Action chips: left-aligned `surface_high` pill with a 5 dp accent dot, 11 sp muted text, 4 dp
  vertical spacing. Failures switch the dot/text to `danger`. They sit in the transcript flow and
  never touch the orb, status pill, or header.
- Message text supports long-press selection. The selection menu also has **Copy message**, which
  copies the whole bubble rather than only the highlighted range.
- Confirmations: the same sheet grammar (26 dp top, dark surface, handle) with a 21 sp title,
  14 sp secondary body, and Cancel / Allow pills. No system-styled dialog on the main surface.
  Long requests scroll between the handle and the pill row, so Allow / Cancel stay visible. The
  sheet opens expanded; drag it down (or tap the handle) to minimize to a 96 dp header peek and
  drag up to expand again. Dragging never dismisses it — the decision stays pending.
- Motion: breathing orb, expanding rings while listening, rotating arc while thinking, soft pulse
  while speaking. Bubble insert/change animations 110–180 ms. No decorative motion elsewhere.

## States

| State | Orb | Pill | Hint | Extra |
| --- | --- | --- | --- | --- |
| Idle | breathing gradient | hidden | "Tap to speak" | attach button; "Laptop offline · tap to type" when `/health` fails |
| Armed | rings driven by mic RMS | hidden | "Speak · tap to cancel" | mic hot, VAD waiting; no network work yet; cancel + pause, "Edit as text" |
| Connecting | faster breathing | "Connecting" | "Tap to cancel" | key fetch + socket after speech is confirmed; retried once; cancel + pause, "Edit as text" |
| Listening | rings driven by mic RMS | hidden | "Tap to send" (auto-send: "Pause to send · tap to finish") | cancel + pause, "Edit as text", partial transcript pill above |
| Paused | dimmed, no rings | hidden | "Paused · tap orb to resume" | cancel + resume, "Edit as text" |
| Sending | rotating arc, animated dots | "Sending…" | "Tap to interrupt" | until the backend accepts the turn |
| Thinking | rotating arc, animated dots | "Thinking…" | "Tap to interrupt" | attach button |
| Tool | rotating arc, animated dots | friendly label, e.g. "Using Spotify…", "Searching the web…" | "Tap to interrupt" | only user-understandable tools; unknown names stay "Thinking" |
| Speaking | soft pulse | "Speaking" | "Tap to interrupt" | stop button visible; spoken replies only |
| Error | idle | hidden | error text in `danger` | tap orb retries |

Push-to-talk: tap starts, tap again sends. Tapping while thinking/speaking interrupts and starts a
new turn. Back behaves like the orb: cancel/send first, then leave the screen. **Send after a pause**
is off by default; enabling it under **Voice & input** ends the turn when Soniox reports an
endpoint pause after speech. A pause before any speech keeps listening, and tapping still sends
immediately.

While a turn is connecting or listening, the orb is flanked by **cancel** (discard the turn and its
audio; the agent is never called) and **pause** (stop the microphone but keep the Soniox session
open, so play or the orb resumes into the same transcript). A paused orb dims and stops its rings.
**Edit as text** stops the turn and moves whatever transcript exists into the composer instead of
sending it. The plus button in both modes opens the system picker (images, PDFs, text, JSON; 8 MB
cap). A removable chip above the orb/composer shows the selected file, and it rides the next spoken
or typed turn. Attachments are Base64-encoded in memory and sent inline to OpenCode as a data URL;
the phone and the laptop keep no uploaded copy. Only text, PNG/JPEG/GIF/WebP, and PDF are visible to
the model; OpenCode substitutes a note for other types.

**Wait for speech** under **Voice & input** is on by default. The orb tap starts local capture at
once, the orb shows **Armed** with mic-driven rings, Silero VAD watches the 32 ms frames, and Soniox
is contacted only after the first speech frame (100 ms onset confirmation). Only then does the pill
say "Connecting": the key fetch and TLS handshake happen while the ~5 s pre-roll keeps buffering, and
it is flushed when the socket opens. A transport failure is retried once 700 ms later before the turn
is dropped, so a brief backend blip does not eat the sentence. A silent tap never opens a session and
returns to idle with "Nothing heard. Tap to speak." after 15 s. With the switch off, the key is
fetched and the socket opened immediately; the pre-roll still covers connect. Dictation starts
capture before its key fetch too, and its partials are never subject to the gate.

The screen probes `/health` every 15 s while visible. When it fails, the idle hint changes to
"Laptop offline · tap to type" and an orb tap shows the offline message instead of starting a
capture whose key fetch cannot succeed; a recovered probe restores idle. Key fetch timeouts are
short (2.5 s connect, 8 s read) so a dead laptop is reported in seconds, not after the old 10 s.

## Composer

A rounded field under the orb accepts typed messages. The send button is a 48 dp gradient circle,
dimmed and disabled while the field is empty; sending clears the field, hides the keyboard, and adds
a normal user bubble before the reply streams. Enter keeps inserting newlines, so the button is the
primary send action. A plus button to its left opens the same picker; a pending file can be sent with
or without text, and appears as a small "Attached · filename" line under the user bubble.

The mic inside the field dictates into the composer rather than starting a voice turn. Partials
replace the live transcript after any text already typed, and tapping the stop icon finalizes the
segment into the field. Dictation never sends, even when **Send after a pause** is on. Tapping the
orb during dictation cancels it and keeps the field text, so only one audio session runs at a time.
Typed messages use the phone locale for TTS (English or Hungarian; anything else falls back to
English). The same language code goes to the backend, which pins the reply language for that turn.

## Implementation notes

- `ConversationActivity` is `AppCompatActivity` with view binding; `MicOrbView` is a custom drawing
  view with no external animation libraries.
- Transcript is a `RecyclerView` + `ListAdapter`; assistant text is updated in place while it
  streams, so it reads as one growing bubble rather than many.
- Replies are split into sentences for TTS, with the next key fetched while the current sentence
  plays, so gaps stay around 10 ms. **More → Settings → Voice & input → Speak replies** (on by
  default) can turn readback off: replies then stream as text only, with no TTS key fetch and no
  Speaking state. Developer voice tests still speak because they are explicit actions.
- Edge-to-edge: `setDecorFitsSystemWindows(false)` plus an insets listener that pads the header and
  the bottom bar; the bar bottom padding uses the larger of the system bars and the IME inset, so the
  composer sits above the keyboard.
- The **Settings** hub opens **Action permissions**, which groups system grants under **ACCESS**:
  notification access, DND access, and contacts/phone. Each row shows granted/missing and opens the
  matching system screen (or the runtime permission prompt); returning to the screen refreshes the
  rows.
- Product rule going forward: new capabilities get a screen, sheet, or inline control that fits this
  grammar. No debug buttons, no raw endpoint text, no default Material dialogs on the main surface.
