# ADR 0003: Defer wake word and always-on listening

- Status: accepted
- Date: 2026-11-21

## Context

Phase 0 proved that a third-party app on this device can hold the Android assistant role, keep a
microphone foreground service alive in background and with the screen off, and that a software
wake-word engine is the only option (the platform hotword API is `@SystemApi`). Prior art
(Home Assistant, Ava, Ayega) shows the remaining cost is battery and pocket-distance reliability,
not feasibility.

The product owner's priority is a *usable assistant*: conversation quality, reliable speech in/out,
real actions across Spotify/Google/Android, and correctness. Wake word is valuable but orthogonal and
expensive in battery, permissions, and lifecycle complexity.

## Decision

1. **Remove wake word and always-on listening from v1 scope.**
2. **Do not depend on the default-assistant role** for core functionality. Activation is: open the app
   and tap, plus any future explicit trigger (quick-settings tile, assist intent, widget).
3. **Keep the Phase 0 assistant-role prototype** as evidence and later reuse; it is not part of the
   shipped flow and must not gate features.
4. **No microphone foreground service in v1.** Microphone is used only while the app is in the
   foreground and actively listening; no continuous capture, no background mic permission rationale.
5. Wake word stays a Phase 7 deliverable with its own ADR, revisited after Phases 1–6 meet their
   exit criteria.
6. ADR 0002 (engine choice) is **deferred**, not withdrawn: microWakeWord primary, openWakeWord
   fallback when Phase 7 starts.

## Consequences

- Simpler permission model: `RECORD_AUDIO` while-in-use only; no FGS microphone, no boot receivers,
  no battery-optimisation exemptions.
- STT/TTS, backend integration, action correctness and integrations become the critical path.
- The `MicProbeService` spike remains in the repo as a diagnostic but is not part of product flows;
  it can be deleted once a real STT pipeline exists.
- Default-assistant / assist-key activation may be added later as a convenience without wake word,
  and does not change this ADR.
