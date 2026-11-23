# Jude invocation options

Date: 2026-11-23. Scope: non-hotword ways to start a Jude turn quickly. Hotword excluded.

## Verdict

Best combination: assistant gesture as primary, home-screen widget as secondary, Quick Settings tile as
tertiary. All three need the same entry path that opens the conversation and starts listening
immediately; the app currently opens idle.

## Options

| Option | Steps | Over other apps | Screen off / locked | Extra permission | Effort |
| --- | --- | --- | --- | --- | --- |
| Assistant gesture | 1 gesture | Yes | Yes | None | Medium |
| Home-screen widget | 1 tap | No | No | None | Low |
| Quick Settings tile | 2 steps | Yes | No | None | Low |
| Launcher shortcut | 2 steps | No | No | None | Low |
| Floating overlay bubble | 1 tap | Yes | No | Overlay | Medium-high |
| Accessibility edge or key gesture | 1 gesture | Yes | Yes | Accessibility | Medium-high |
| Headset or media button | 1 press | Yes | Yes | None | Medium |
| Existing assistant phrase | 2 phrases | Yes | Yes | Google app | Low |

## Notes

- Assistant gesture: uses the default-assistant role already proven on this device. Fastest path and
  no new permission. Requires wiring the voice session to the conversation screen. Verify the exact
  gesture on HyperOS.
- Home-screen widget: fastest one-tap path when the phone is unlocked and on the home screen.
- Quick Settings tile: reliable from any app, but needs the shade opened first.
- Floating overlay: one tap anywhere, but persistent overlay, battery cost, and HyperOS kill risk.
- Accessibility gesture: global and screen-off capable, but broad permission and gesture conflicts.
- Headset or media button: good only for earbud use; conflicts with media playback controls.
- Existing assistant phrase: opens Jude but does not start listening, and depends on Google app
  routing; treat as fallback.

## Recommendation

1. Assistant gesture.
2. Home-screen widget.
3. Quick Settings tile.

Implement one shared entry path first. It is required by every option above.
