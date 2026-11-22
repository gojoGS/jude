# Spike B: wake-word engine comparison

Date: 2026-11-21. Target: on-device, always-listening, no root, Android 15 (API 35), HyperOS 2, Redmi 12 (mtk).
Wake phrase candidates: **"Hey Jude"**, "Hey OpenCode".

## First finding: the OS will not do hotword detection for us

`android-36/android.jar` public SDK for `VoiceInteractionService` exposes only
`onReady`, `onShowSessionFailed`, `onPrepareToShowSession`, `showSession`,
`onGetSupportedVoiceActions`, `setUiState`-style helpers. There is **no**
`createHotwordDetector`, and `AlwaysOnHotwordDetector` / `HotwordDetector` /
`HotwordDetectionService` are not in the public SDK (they are `@SystemApi`).

Consequence: hardware/DSP hotword is unavailable to a normal app, even when it is the
default assistant. Wake word must be **software, in-process, continuous 16 kHz audio**.
Good news from Spike A: the microphone foreground service survives background and screen-off,
so in-app detection is viable.

## Candidates

### openWakeWord
- Code: **Apache-2.0**. Pre-trained models: **CC BY-NC-SA 4.0** (non-commercial, share-alike).
- Engine: two frozen ONNX/TFLite stages (melspectrogram → Google speech-embedding backbone) plus a
  tiny per-phrase classifier. 80 ms frames, 16 kHz mono.
- Accuracy: author targets <5% false-reject and <0.5 false-accept/hour for included models; compares
  favourably with Porcupine on the Alexa/hey-mycroft benchmarks (small samples, self-reported).
- Custom phrases: yes, synthetic-TTS training via Colab in <1 h; quality depends on negative data
  (~30k hours used for shipped models). Threshold tuning expected.
- Language: English only (English TTS data). Fine here: wake phrase English, Hungarian handled by STT.
- Android: multiple ports exist, all Apache-2.0, all port the same three-model pipeline:
  - `xyz.rementia:openwakeword` (Kotlin, ONNX Runtime, Maven Central, Apache-2.0)
  - `msnilsen/openwakeword-android`, `Willy8m/openWakeWord-Android`, `hasanatlodhi/OpenwakewordforAndroid`
- Runtime cost: small (3–4 MB of models total, tens of millions of MACs/second), no account, no
  network, no key validation.

### Picovoice Porcupine
- Engine: closed-source native library; bindings Apache-2.0. Maven `ai.picovoice:porcupine-android:4.0.2`
  (published 2026-06).
- Accuracy/runtime: strongest commercial option, best-documented benchmarks, lowest CPU.
- Custom keywords: `.ppn` models trained in Picovoice Console (self-service).
- Licensing: requires an `AccessKey` (account + online validation). Docs CTA is "Free Plan", but
  `picovoice.ai/pricing/` now redirects to `/contact` — commercial terms are not public in 2026.
  Free tier is understood to be personal/non-commercial; commercial use needs a paid agreement.
- Languages: English, Chinese, French, German, Italian, Japanese, Korean, Portuguese, Spanish.
  **No Hungarian** (wake phrase can still be English).
- Fit: excellent engine, but it makes an "open, self-hostable, no-account" product depend on a
  closed binary with per-deployment keys. Acceptable as a benchmark baseline, not as the default.

### sherpa-onnx keyword spotting (KWS)
- Code and models: **Apache-2.0**, open-vocabulary KWS (a tiny streaming transducer ASR restricted to
  a keyword list by beam search).
- Models: `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (English) and
  `zh-en-3M-2025-12-20`; int8 encoder ~4.6 MB; latency 160 ms (chunk-8) or 320 ms (chunk-16).
- Custom phrases: no retraining; write a keywords file (`HEY JUDE`) and convert to tokens with
  `sherpa-onnx-cli text2token`.
- Android: Java/Kotlin API, but integration is build-from-source with the NDK (no official Maven
  AAR); prebuilt demo APKs exist. Heavier build and larger native surface than openWakeWord ports.
- Risk: open-vocabulary accuracy for short arbitrary English phrases is unproven in the field;
  thresholds (`boosting score`, `trigger threshold`) need tuning per phrase.
- Bonus: same runtime can later do streaming STT and VAD (silero), which is attractive for Phase 1.

### Considered and rejected for now
- **microWakeWord** (`kahrendt/microWakeWord`): Apache-2.0, TFLite-micro, designed for ESP32-class
  hardware. Interesting fallback if Android CPU/battery proves bad, but not an Android-first path.
- **Vosk** grammar-constrained decoding: Apache-2.0 and Android-friendly, but a full ASR (~40 MB+)
  doing keyword spotting is heavier than a dedicated KWS model.
- **Snowboy / Mycroft Precise**: unmaintained, accuracy well below current options.

## Prior art: everyone hits the same wall

Confirmed independently, not just from our `javap`:

| Source | What it says |
| --- | --- |
| AOSP `VoiceInteractionService.java` (main, 2026) | `createAlwaysOnHotwordDetector`, `createHotwordDetector` are `@SystemApi` + `@RequiresPermission(MANAGE_HOTWORD_DETECTION)`; `SoftwareHotwordDetector` is constructed internally only. Hidden from the public SDK. |
| StackOverflow 26834163 (2014, 39 upvotes) | Third-party apps cannot use `AlwaysOnHotwordDetector`; needs `MANAGE_VOICE_KEYPHRASES` (`signature\|system`). "I don't think third-party applications can make use of this API." |
| StackOverflow 58813070 (2019) | Assist app implements `VoiceInteractionService` + `AlwaysOnHotwordDetector.Callback`, gets `onReady`, never gets hotword callbacks. Unanswered/dead end. |
| Home Assistant Android #4201 (open since 2024, 108 👍) | Long-running request for wake words on Android; still open, no built-in support. |
| HA maintainer, Jan 2026 (#4201 comment) | "Google has restricted the `HotwordDetection` API behind `@SystemApi` … we must keep the CPU active while listening, which will impact battery life." |
| HA Android PR #6312 (merged Feb 2026) | Proof-of-concept local wake word using **microWakeWord** + TFLite-micro via JNI, behind DevPlayground. Author: manually starting the service does **not** work in the background unless the app is the default assistant. |
| `brownard/Ava` (188★, Apache-2.0) | microWakeWord on Android, up to 2 models, custom models via JSON+TFLite. README: continuous mic is a battery drain; "Android does not allow non-system apps to listen 'passively' like the built in assistants." |
| `JPInert/android-dsp-wakeword` | DSP wake word on Snapdragon, but driven from a **root** shell — confirms DSP path needs privilege. |
| `fubarpie/ayega` | openWakeWord-based custom wake word app; still "under early development and not functioning yet"; also documents the CC BY-NC-SA model problem. |
| VoxRT (2026) | New commercial on-device wake word SDK for Android — market gap exists precisely because the OS blocks it. |
| EU DMA / Alphabet interoperability spec (Aug 2026) | HA maintainers expect third-party hotword API access may become mandated. Watch item, not a dependency. |

Practical reports from HA users: detection is "hit-and-miss" in a pocket, no feedback chime, battery concern. So software hotword on a phone is feasible but not free — reliability and power are the real phase-0 risks, not API access.

## Comparison

| | openWakeWord | Porcupine | sherpa-onnx KWS |
| --- | --- | --- | --- |
| License (engine) | Apache-2.0 | closed binary (bindings Apache-2.0) | Apache-2.0 |
| Model license | CC BY-NC-SA (pre-trained), custom = own | commercial EULA | Apache-2.0 |
| Account / key / phone-home | none | AccessKey required | none |
| Custom phrase | train model (~1 h, synthetic) | console training | keywords file, no training |
| English accuracy | good, threshold-dependent | best | unproven for short phrases |
| Hungarian | n/a (English only) | not supported | not supported (zh/en models) |
| Android integration | ONNX Runtime / Kotlin ports on Maven | one Maven artifact | NDK build + Kotlin API |
| Runtime footprint | very small | smallest | small (int8 ~5 MB) |
| Extra value | — | — | VAD + streaming ASR in same runtime |
| Openness fit | high | low | high |

## Recommendation (revised after prior-art review)

Prior art shifts the primary engine from openWakeWord to **microWakeWord**, because the dominant cost
of software hotword on a phone is CPU/battery, not model accuracy:

1. **Primary: microWakeWord** (Apache-2.0 tooling/models from OHF-Voice; TFLite-micro via JNI).
   Designed for ESP32-class hardware, so it is the cheapest per-frame option; it is already running
   in a production Android app (Home Assistant companion, PR #6312) and in `brownard/Ava`. Custom
   phrase models are supported and shipped as `model.tflite` + JSON config. Cost: NDK/CMake build and
   a harder training pipeline than openWakeWord.
2. **Fallback: openWakeWord** (Apache-2.0 code, ONNX Runtime). Easiest path to a custom "Hey Jude"
   model (Colab, synthetic TTS) and a Maven Kotlin binding, but heavier CPU. Keep it behind the same
   detector interface so the engine stays a config choice.
3. **Benchmark: sherpa-onnx KWS English** (Apache-2.0; also future VAD/ASR runtime).
4. **Porcupine: measurement baseline only.** Closed engine, AccessKey, non-public pricing, no
   Hungarian; not a dependency of an "open, self-hostable" assistant.

Two design consequences from prior art:

- **Default-assistant role is mandatory** for background listening (HA's implementation disabled the
  feature unless the app is the default assistant). Our Phase 7 dependency is therefore real, not
  optional polish — Spike A already proved we can hold the role on this device.
- Users report pocket-distance reliability problems and no audible feedback. The probe must measure
  detection at realistic distances and the product needs a wake chime.

**Phrase choice: "Hey Jude"** (2 syllables + name) over "Hey OpenCode" — shorter phrases detect
better and cheaper; "OpenCode" is an unusual token sequence for synthetic TTS and for the KWS
decoder. Make the phrase a config value either way.

## Measurement plan (next implementation step)

1. Add a `WakeWordProbe` path to the existing app: `AudioRecord` 16 kHz mono inside
   `MicProbeService` (FGS, microphone type) → detector interface with two implementations:
   microWakeWord (TFLite-micro/JNI) first, openWakeWord (ONNX Runtime) second. Score with threshold +
   debounce, dispatch a wake event.
2. Phrases: "Hey Jude" custom model; `hey jarvis` pre-trained model as a control; optional
   "Hey OpenCode" custom model.
3. Metrics per engine: detection rate at 0.3 m / 1 m / 3 m (20 attempts each), false accepts over 1 h
   of TV/music/podcast audio, median detection latency (frame score → event), CPU per 80 ms frame
   (`Debug.threadCpuTimeNanos`), RSS, battery delta over 30 min (`dumpsys batterystats`), and behaviour
   with screen off + Doze.
4. Tune threshold for the <0.5 false-accept/hour target before judging false-reject rate.

## Sources

- `github.com/dscripka/openWakeWord` (README: architecture, licensing, English-only, training)
- `github.com/Picovoice/porcupine` (README: Android SDK, languages, AccessKey, custom keywords)
- `k2-fsa.github.io/sherpa/onnx/kws/*` (open-vocabulary KWS, keywords file, model sizes/latency)
- Maven Central metadata: `ai.picovoice:porcupine-android:4.0.2`
- GitHub search API: openWakeWord Android ports (Apache-2.0 except one `NOASSERTION`)
- `javap android-36/android.jar android.service.voice.VoiceInteractionService` (no hotword API)
