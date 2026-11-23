# Rooted hotword routes 1 and 2

Date: 2026-11-23. Target: Redmi 12 (`sea`), HyperOS 2, Android 15. Scope: Magisk/KernelSU root.
Sources: AOSP master (`core/res/AndroidManifest.xml`, `PermissionManagerServiceImpl`,
`VoiceInteractionService`, `VoiceInteractionManagerService`) and `docs/environment.md`.

## Verdict

Both routes are viable. Route 2 is the lower-risk near-term path. Route 1 is the only path to a
system-managed custom phrase. Root does not remove the CPU cost of software detection.

## Route 1: systemize Jude, use the system hotword slot

Mechanism: install Jude as a system app, keep it as default assistant, declare a hotword detection
service, and use the system hotword detector API.

What root supplies:

- `isSystem()` status for Jude, without an OEM platform signature.
- `MANAGE_HOTWORD_DETECTION`, granted because the permission is `internal|preinstalled` and the
  grant logic accepts preinstalled system apps.
- Default assistant role is already proven on this device.

Remaining constraints:

- Hidden API access needs an exemption; the hotword API is `@SystemApi`, not public SDK.
- The detection service must be an isolated process and declared in the assistant metadata.
- The framework may prefer the DSP path; this device reports that a hotword detection service is
  not required.
- Detection-service audio and lifecycle behaviour on HyperOS is unverified.
- No vendor keyphrase is needed for the phrase-agnostic detector, but that detector's binding
  behaviour on this ROM is unverified.

Result: "Hey Jude" can be system-level and screen-off capable, with lifecycle owned by the OS.

Cost: high. Hidden API fragility, detection-service binding uncertainty, OEM divergence.

Estimate: 1-2 weeks for a spike; production hardening longer.

Bail conditions: detector fails to bind; no continuous audio reaches the detection service; HyperOS
kills the isolated process.

## Route 2: systemize Jude, keep the in-app detector

Mechanism: same systemize step; Jude keeps its own software wake word while running as a system app.

What root supplies:

- Immunity from HyperOS background kill and Doze restrictions.
- No foreground-service constraint for the microphone.
- Microphone priority and restart after reboot.
- The existing detector code stays unchanged.

Remaining constraints:

- CPU listening cost is unchanged; battery remains the main cost.
- Audio conflicts with calls and other assistants still need handling.
- No OS-level hotword integration.
- Detection stops if the app process crashes.

Result: reliable "Hey Jude", but not OS-integrated.

Cost: low-medium.

Estimate: days.

## Comparison

| | Route 1 | Route 2 |
| --- | --- | --- |
| Custom phrase | Yes | Yes |
| OS-managed lifecycle | Yes | No |
| Screen-off detection | Yes, if binding works | Yes, via the app |
| Battery | Software detection cost | Software detection cost |
| Hidden API dependency | Yes | No |
| OEM divergence risk | High | Low |
| Effort | High | Low |

## Recommendation

Build Route 2 first: it delivers the feature with bounded risk. Attempt Route 1 only if OS-level
integration is required, and timebox it with the bail conditions above. Keep both behind the same
detector interface so Route 1 can replace Route 2 without product changes.

## Open questions

- Does HyperOS treat a systemized APK as `isSystem()` for the permission grant.
- Does the phrase-agnostic detector bind on this exact ROM.
- Does the detection service receive continuous audio on a device that does not require it.
- Does the assistant role and systemized install survive HyperOS updates.
