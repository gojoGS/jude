# Environment baseline (Phase 0)

Collected 2026-11-21. Facts only; no decisions yet beyond those marked.

## Target device

| Item | Value |
| --- | --- |
| Device | `bz-phone` (Tailscale node `100.91.114.120`, android) |
| Model / codename | Xiaomi Redmi 12, `23030RAC7Y`, codename `sea` (mtk) |
| ROM | HyperOS 2.0 (`OS2.0.211.0.VHZEUXM`), build `AP3A.240905.015.A2` |
| Android version | Android 15 (API 35) |
| Root | not available (hard constraint) |
| adb | wireless debugging over Tailscale: `adb connect 100.91.114.120:<port>` (port changes per reboot; 5555 closed) |

### Assistant state observed (2026-11-21)

- Registered `VoiceInteractionService` implementations (4): Google GSA, Perplexity, Claude, ChatGPT
  → third-party assistant services are installable and recognized on this ROM, not just AOSP/OEM.
- Current default: `com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService`.
- `dumpsys voiceinteraction`: `mEnableService: true`, `mIsHdsRequired: false` (device does not require a separate hotword-detection service).
- Google keyphrase models enrolled under user 0 (OEM/Google hotword path in use; not accessible to third-party apps).
- Battery: stock `deviceidle` whitelist only; HyperOS background-kill behaviour still unverified for our app.

Implications:
- Continuous-mic/hotword rules on API 35 are the governing constraints (`FOREGROUND_SERVICE_MICROPHONE`, background start restrictions).
- Real-device validation needs the phone online plus USB or wireless debugging.

### Speech services (decided 2026-11-21)

| Item | Value |
| --- | --- |
| STT + TTS vendor | **Soniox** — `stt-rt-v6` (WebSocket, PCM s16le 16 kHz) and `tts-rt-v2` (WebSocket) |
| Languages | English + Hungarian both supported (vendor list); quality to be measured |
| Auth | long-lived key server-side only; app uses short-lived temporary keys (Phase 2 endpoint) |
| On-device fallback | Google TTS engine and AiAi recognizer remain available but are not the product path |
| Device locales | `en-GB`, `hu-HU` |

## Homelab / network

| Item | Value |
| --- | --- |
| Server | `bz-server`, Debian 13 (kernel 6.12), `100.92.162.72` |
| Access | `ssh homelab-opencode` (user `opencode-agent`) |
| Existing services | adguard-home, bookstack, fanniora, forgejo, homepage, jellyfin, miniflux, minio, obsidian-livesync, pgdb, photoprism, portainer, qbittorrent, syncthing, traefik |
| OpenCode on server | not installed |
| Backend host (chosen) | **bz-laptop** — same machine as the dev environment, `100.106.18.104` |
| Transport | Tailscale |

Tradeoff accepted: laptop backend is not always-on; assistant availability tied to laptop being awake. Revisit if that becomes painful (move to `bz-server`).

## Google

| Item | Value |
| --- | --- |
| GCP project (chosen to reuse) | `optimum-vine-338111` |
| Existing OAuth client | desktop client at `C:\Users\barth\.config\gws\client_secret.json` |
| Account | `barthazoli00@gmail.com` |
| Existing MCP | `workspace-mcp` (gmail, drive, calendar, docs, sheets, slides, tasks, contacts, forms) |
| Gap | Android app needs a separate Android OAuth client (package name + signing SHA-1); desktop client cannot be used on device |

## Spotify

| Item | Value |
| --- | --- |
| Account tier | Premium |
| Chosen interfaces | official Android App Remote SDK + Web API, Spotify Connect |
| Gap | Spotify Developer app registration, redirect URI, Android package + SHA-1 fingerprint |

## Dev environment (local)

| Item | Value |
| --- | --- |
| OS | Windows, pwsh shell |
| OpenCode config | `C:\Users\barth\.config\opencode\opencode.jsonc` |
| Providers | `opencode-go` configured |
| JDK | 21 (`scoop` openjdk21) |
| Gradle | 9.9.2 (`scoop`; no wrapper committed yet) |
| AGP | 9.5.2 with built-in Kotlin (standalone Kotlin plugin rejected) |
| Android SDK | `%LOCALAPPDATA%\Android\Sdk`, platforms 34/36/36.1/37, build-tools 34/36/37, adb present |
| Android Studio | not installed |
| Device install | works after enabling HyperOS **Install via USB**; adb otherwise fails `INSTALL_FAILED_USER_RESTRICTED` |

## Open questions still blocking Phase 0 spikes

1. Phone signing SHA-1 for Spotify + Google Android OAuth clients (needed Phase 3/5, not Spike A).
2. Whether the laptop stays awake long enough for Spike B streaming tests (may need to disable sleep temporarily).
