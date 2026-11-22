# ADR 0002: Wake-word engine — microWakeWord first, openWakeWord fallback

- Status: deferred (superseded in scope by ADR 0003; engine decision retained for Phase 7)
- Date: 2026-11-21
- Context: `docs/spikes/wake-word.md`

## Context

The public Android SDK exposes no hotword API (`createHotwordDetector` /
`AlwaysOnHotwordDetector` are `@SystemApi` + `MANAGE_HOTWORD_DETECTION`;
`SoftwareHotwordDetector` is framework-internal). Third-party apps must run their own detector on
continuous 16 kHz audio. Prior art confirms this (StackOverflow, Home Assistant Android, Ava,
`android-dsp-wakeword`, Ayega) and adds the real constraint: CPU/battery cost, not API access.
HA's implementation also requires the app to be the default assistant for background listening.

## Decision

1. **microWakeWord** is the primary engine: Apache-2.0, TFLite-micro via JNI, smallest CPU, already
   proven in production Android apps (HA companion #6312, `brownard/Ava`), custom models as
   `.tflite` + JSON.
2. **openWakeWord** stays as the fallback/easy-training path behind the same detector interface,
   because its custom-model pipeline (Colab, synthetic TTS) is much cheaper to run than
   microWakeWord's.
3. **sherpa-onnx KWS** is the measurement baseline and candidate for the later VAD/ASR runtime.
4. **Porcupine** is never a shipped dependency (closed engine, AccessKey, non-public pricing, no
   Hungarian).
5. Wake phrase defaults to **"Hey Jude"**, configurable; STT language is independent.
6. Detector work lives in the existing microphone foreground service; no second audio pipeline.
7. Being the default assistant is a **hard requirement** for background wake-word operation, so
   Phase 7 is on the critical path, not optional polish.

## Consequences

- Build complexity rises: NDK/CMake and JNI for microWakeWord, versus an ONNX Runtime AAR.
- Model licensing must be verified per shipped model; store model provenance with the assets.
- We must measure CPU/battery and pocket-distance reliability ourselves; community reports suggest
  both are real risks.
- The EU DMA interoperability decision (Aug 2026) may eventually open the DSP hotword API. The
  detector interface keeps that a swap, not a rewrite.
- A wake chime is required product behaviour (users cannot tell whether detection fired).
