# Android APIs for the assistant gesture solution

Date: 2026-11-23. Companion to `docs/spikes/assistant-gesture.md`.

## Role and session

| API | Purpose |
| --- | --- |
| `RoleManager` (`ROLE_ASSISTANT`, `isRoleHeld`, `createRequestRoleIntent`) | Check and request the default-assistant role |
| `ActivityResultContracts.StartActivityForResult` | Capture the role consent result |
| `VoiceInteractionService` (`onReady`, `onLaunchVoiceAssistFromKeyguard`) | System entry point for the assistant role and keyguard invocation |
| `VoiceInteractionSessionService` (`onNewSession`) | Creates the session when the gesture fires |
| `VoiceInteractionSession` (`onShow`, `setKeepAwake`, `finish`) | Session lifecycle and wake state |
| Manifest `BIND_VOICE_INTERACTION` permission, voice-interaction metadata | Registers the assistant and its session service |

## Handoff to the conversation

| API | Purpose |
| --- | --- |
| `VoiceInteractionSession.startAssistantActivity` | Start the conversation screen with assistant privileges, including from the lock screen |
| `Intent` with explicit action and entry marker | Distinguish gesture entry from a normal app open |
| Activity single-instance launch mode and `onNewIntent` | Handle warm starts without stacking |
| `Intent.ACTION_ASSIST` | Manual fallback trigger where the system gesture is unavailable |
| `VoiceInteractionSession.getAssistState`, `AssistStructure`, `AssistContent` | Optional screen context for the first turn |

## Lock screen and display

| API | Purpose |
| --- | --- |
| `Activity.setShowWhenLocked` | Show the conversation over the keyguard |
| `Activity.setTurnScreenOn` | Wake the display for voice entry |
| `KeyguardManager.isDeviceLocked`, `requestDismissKeyguard` | Require unlock before sensitive actions |
| Session show flags | Identify gesture, keyguard, and assist sources |
| `PowerManager.isInteractive` | Optional screen-state check |

## Audio and speech

| API | Purpose |
| --- | --- |
| `RECORD_AUDIO` permission, `checkSelfPermission`, `requestPermissions` | Microphone access while the conversation is visible |
| `AudioRecord`, `MediaRecorder.AudioSource.VOICE_RECOGNITION` | Capture path already used by the app |
| `AudioManager.requestAudioFocus` with `AudioFocusRequest` | Take and release audio focus per turn |
| `AudioAttributes` with assistant usage | Focus request and output routing |
| Soniox STT and TTS clients | Existing speech pipeline, not an Android API |
| `TextToSpeech` | Spike session only; not required by the product path |

## Lifecycle

| API | Purpose |
| --- | --- |
| `Activity.onResume`, `onPause`, `onNewIntent` | Start listening on entry and release the microphone on exit |
| `Activity.setIntent` | Refresh the entry marker on warm start |

## Optional later

| API | Purpose |
| --- | --- |
| `AppWidgetProvider`, `RemoteViews`, `PendingIntent` | Home-screen widget |
| `TileService` | Quick Settings tile |
| `ShortcutManager`, static shortcuts | Launcher shortcut |

## Not used

- Hotword and keyphrase APIs.
- Overlay permission.
- Accessibility services.
- Microphone foreground service in the gesture path.
- Media button handling.
