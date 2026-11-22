# ADR 0001: Native Android client, OpenCode as the only agent runtime

- Status: accepted
- Date: 2026-11-21

## Context

`INIT.md` requires a hands-free Android assistant whose reasoning, tool selection and session state
live in OpenCode, with the phone acting as a voice + Android-capability client. Phase 0 had to
establish that the Android side can even hold the assistant role and the microphone.

## Decisions

1. **One native Kotlin app** (`dev.jude.assistant`), no cross-platform framework. The app needs
   `VoiceInteractionService`, `VoiceInteractionSession`, FGS microphone handling and
   `Spotify AppRemote`, all of which are Android-native surfaces.
2. **`minSdk` 35, `targetSdk` 35, `compileSdk` 36.** Target device is Android 15; compiling against
   the newest installed platform is enough and avoids an API-35 platform download.
3. **AGP 9.5.2 with built-in Kotlin, Gradle 9.9.2, JDK 21.** The standalone
   `org.jetbrains.kotlin.android` plugin is rejected by AGP 9 and must not be applied.
4. **No UI framework yet.** Spike screens use plain `android.app.Activity` + programmatic views.
   Compose/AppCompat is a Phase 1 decision, not a Phase 0 one.
5. **Backend = OpenCode `serve` on `bz-laptop`, transport Tailscale.** Accepted tradeoff: not
   always-on. Moving to `bz-server` later is a config change, not an architecture change.
6. **Google integrations reuse GCP project `optimum-vine-338111`** and the existing `workspace-mcp`;
   an Android OAuth client (package + SHA-1) is added in Phase 5.
7. **Spotify uses the official App Remote SDK + Web API** on a Premium account. No reverse-engineered
   endpoints.
8. **No local agent loop.** The client sends transcribed text/audio results to OpenCode and renders
   spoken/streamed output; it must not grow its own planner.

## Consequences

- Everything voice-related is constrained by Android's assistant and FGS rules; feasibility was
  verified on the real device before committing (see `docs/feasibility.md`).
- HyperOS adds an install/autostart friction layer that must be documented for users.
- A laptop backend means the assistant is unavailable when the laptop sleeps; that is acceptable for
  development but will likely need revisiting before daily use.
- Zero third-party dependencies so far keeps builds fast and the dependency audit trivial; adding
  Compose or a wake-word engine is an explicit, reviewable step.
