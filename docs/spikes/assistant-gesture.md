# Assistant gesture solution

Date: 2026-11-23. Scope: invoke Jude with the system assistant gesture. No hotword.

## Shape

User performs the system assistant gesture. Jude opens directly into a listening conversation, then
returns to the previous app when closed. No launcher step, no widget, no extra permission.

## Flow

1. Jude holds the default-assistant role. One-time setup; the app checks the role on start and offers
   a setup action when missing.
2. User triggers the system assistant gesture.
3. The framework starts the existing voice interaction service and creates a session.
4. The session starts the conversation screen as a voice activity, then closes itself.
5. The conversation screen detects the explicit entry and starts listening after it resumes.
6. Closing Jude releases the microphone and returns to the previous app.

## Device behaviour

- Gesture source depends on HyperOS and navigation mode: long-press power, corner swipe, or
  long-press home in three-button navigation.
- Verify on the device which gesture HyperOS routes to the default assistant. If none does, the
  gesture option is unavailable and the widget or tile remains the primary path.
- Lock-screen invocation arrives through the existing keyguard callback in the voice interaction
  service. HyperOS keeps its lock screen above third-party windows even when the activity declares
  `showWhenLocked`, so the conversation asks the keyguard to step aside instead.

## Required changes

- Replace the spike session UI with a thin session that starts the conversation screen and exits.
- Add one explicit entry marker that opens the conversation and starts listening; normal app opens
  stay idle.
- Mark the conversation screen single-instance so warm starts do not stack.
- Handle the entry in both cold start and warm start.
- Show over the lock screen and turn the screen on for voice entry.
- Ignore repeated gestures while a turn is already active.
- Release the microphone on pause, stop, and back.
- Add the assistant-role check and setup prompt.

## Behaviour matrix

| State | Result |
| --- | --- |
| Unlocked, any app | Conversation opens over the app; back returns |
| Screen off | Screen turns on; listening starts once the UI is visible |
| Locked | Keyguard is dismissed (or unlock prompt on a secure lock), then listening starts |
| During a call or other active microphone | Refuse with a short message |
| Already listening | Ignore duplicate trigger |
| Role lost after update | Prompt to restore the role |

## Risks

- HyperOS may not map any gesture to the assistant.
- Power long-press may open the power menu instead.
- Voice activity start rules vary by ROM; verify cold and warm start.
- HyperOS aborts a background activity start from the assistant process until the session window is
  actually drawn; the session waits for its first frame plus a short surface delay.
- HyperOS keeps a third-party window behind the lock screen; unlock is required on a secured lock.
- Full-screen conversation replaces the previous screen rather than floating over it.
- Making Jude default disables the Google hotword; accepted since hotword is out of scope.

## Effort

- Session-to-conversation wiring and entry path: 2-4 days.
- Lock screen, screen off, audio focus, duplicate handling: 2-3 days.
- Role setup and state checks: 1-2 days.
- Device verification and tuning: 2-3 days.

Total: roughly 1-2 weeks.

## Acceptance checks

- Gesture works from cold start and warm start.
- Time from gesture to visible listening indicator is acceptable.
- Back returns to the previous app.
- Microphone is released when Jude closes.
- Locked and screen-off invocation works.
- No duplicate sessions or duplicate listening.
- Role survives reboot; role loss is detected after updates.
- Normal app launch does not start listening.

## Device verification (2026-11-23)

Tested on the Redmi 12 with Jude set as the assistant role.

- Navigation mode is three-button. Corner-swipe gestures are not active.
- Assist key and long-press Home route to Jude.
- Long-press Power routes to Jude; HyperOS maps it to the assistant, not the power menu.
- Cold start (app killed): session starts, conversation opens, listening starts.
- Warm start (conversation already open): conversation receives the new entry and starts listening.
- From another app: conversation opens over it, back returns to that app.
- Normal app launch stays idle; no microphone capture starts.
- Lock screen: power long-press opens the conversation, dismisses the lock screen (swipe lock),
  and listening starts once the window has focus.
- Microphone stops on back, and only one capture starts per gesture.

Implementation notes:

- `JudeSession` renders a session window, waits for its first frame plus a short delay, then calls
  `startAssistantActivity`. Starting before the window is visible is aborted by HyperOS with
  "Abort background activity starts".
- `ConversationActivity` reads the one-shot `voice_entry` extra in `onCreate` and `onNewIntent`,
  switches to talk mode, and starts listening once the window has focus.
- `SettingsActivity` has a Digital assistant row that requests the assistant role.
