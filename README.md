# Jude

Android voice assistant. OpenCode runs the agent on a LAN or Tailscale host; the phone handles
audio, UI, and device actions.

## Requirements

- JDK 21
- Gradle 9.x (no wrapper committed)
- Android SDK 36 / build-tools 36.0.0
- OpenCode CLI on the backend host
- Soniox API key

## Backend setup

1. Create the config:

   ```powershell
   Copy-Item config/config.example.json config/config.json
   ```

   ```json
   {
     "bind": "100.x.y.z",
     "port": 8787,
     "token": "generate-with-openssl-rand-hex-32",
     "opencodePort": 4097,
     "mcpPort": 8788,
     "feedbackMcpPort": 8789,
     "feedbackRepo": "gojoGS/jude",
     "githubToken": "",
     "serverName": "Jude",
     "tls": false
   }
   ```

   `token` is required and is the **bootstrap/admin** token: it can create, list, rotate, and revoke
   device tokens, but phones normally use their own per-device token. `serverName` is shown in the
   app's Connection screen. `tls` opts into HTTPS with a self-signed certificate generated on first
   run; see below.

   Runtime state lives outside the checkout in `JUDE_HOME`, defaulting to `%LOCALAPPDATA%\Jude` on
   Windows and `$XDG_STATE_HOME/jude` (or `~/.local/state/jude`) elsewhere. The database,
   attachments, pairing code, settings, TLS material, and the generated `workspace/` all live
   there. Relative `workspace`, `attachmentsDir`, `databaseFile`, and `pairingFile` values in
   `config.json` resolve against the home; absolute values win. A `config.json` inside the home is
   used when present.

2. The backend generates `workspace/opencode.json` from
   `backend/src/main/resources/agent/opencode.json` at startup, so the `jude` agent and both
   loopback MCP endpoints always match the running process; do not edit the generated file by hand.
   The agent model and tool-step limit come from the template and `home/settings.json`. They can
   also be changed from **Settings → Model & limits** in the app: the model override applies to the
   next turn, and the step limit is rendered into the workspace config for new sessions.

3. Provide the Soniox long-lived key, either as `SONIOX_API_KEY` or in the repo-root
   `local.properties`:

   ```properties
   soniox.apiKey=...
   ```

4. Optional: GitHub issue feedback. Create a fine-grained token with **Issues: write** for
   `feedbackRepo`, then set `GITHUB_TOKEN` or `githubToken`. Leave it empty to disable the tool.

5. Optional: Google Workspace. Add the `google-workspace` MCP server (`uvx workspace-mcp`) to your
   global OpenCode config. Writes stay denied except the allowlist in the generated workspace
   `opencode.json`. When the backend and the sidecar share a Docker network, name the sidecar
   service `google-mcp` and point the MCP URL at `http://google-mcp:8000/mcp`; the sidecar image
   advertises `WORKSPACE_EXTERNAL_URL=http://google-mcp:8000` so attachment links are reachable
   from the backend.

6. Start the backend:

   ```powershell
   gradle :server:run
   ```

   `GET http://<bind>:8787/health` is unauthenticated. `opencode`, `events`, and `tools` should
   become true once OpenCode and the MCP catalogs connect.

Allow inbound TCP 8787 in the host firewall.

## Pairing a phone

No shared secret is typed into the app. On startup, if no device is paired, the backend prints an
8-character code and writes it to `config/pairing.txt` (owner-only where the OS allows). The code
expires after 10 minutes and works once. In the app open **Settings → Connection**, enter the laptop
host and port plus the code; the backend returns a per-device token that the phone stores encrypted
with an Android Keystore AES-GCM key.

Admin commands (all with the bootstrap `token` from `config/config.json`):

| Route | Auth | Purpose |
| --- | --- | --- |
| `POST /pair/code` | bootstrap | Print and persist a fresh pairing code |
| `POST /pair` | none, code-gated | `{ code, deviceName }` → `{ deviceId, token, serverName, tlsFingerprint? }` |
| `POST /devices` | bootstrap | `{ name }` → `{ deviceId, token }` |
| `GET /devices` | bootstrap | Device ids, names, created/seen times, revocation (never tokens) |
| `POST /devices/{id}/rotate` | bootstrap or that device | New token; the old one stops immediately |
| `DELETE /devices/{id}` | bootstrap | Revoke; the device's token now gets 401 |

The bootstrap token keeps working for every authenticated route, so an existing install that only
sets `backend.url` and `backend.token` keeps working after the app migrates them into the pairing
store on first run.

## TLS (optional)

Set `"tls": true` in `config/config.json`. On first run the backend uses the JDK's `keytool` to
generate a PKCS12 self-signed certificate under `<home>/tls/`, prints its SHA-256 fingerprint, and
serves HTTPS on the configured port. If generation fails the server logs the reason and serves plain
HTTP instead; startup is never blocked by TLS.

Pair over `https://host:port` (or just `host:port` — the app tries HTTP, then HTTPS). The app pins
the fingerprint returned by `POST /pair` and rejects a changed certificate. **Settings → Connection
→ Test connection** reports the mismatch and offers an explicit **Trust new certificate** action.
`GET /tls/fingerprint` is unauthenticated and returns only the public digest, for that action.

## App setup

1. Create `local.properties` in the repo root:

   ```properties
   sdk.dir=C\:\\Users\\<user>\\AppData\\Local\\Android\\Sdk
   soniox.apiKey=...
   spotify.clientId=...
   ```

   `spotify.clientId` is optional. `soniox.apiKey` is read by the backend, not the app.

   `backend.url` and `backend.token` are optional compile-time defaults for debug builds. They are
   migrated into the encrypted backend connection store on first run, so current debug installs do
   not need to re-pair. Release builds ship neither; pair from **Settings → Connection** or enter a
   URL and token in **Settings → Integrations → Backend connection**. Both screens write the same
   store, and a paired device also pins the TLS fingerprint there.

2. Optional: Spotify. Create an app at <https://developer.spotify.com/dashboard>, add the exact
   redirect URI `jude://spotify-callback`, put its client ID in `local.properties`, rebuild, then
   connect from **Settings → Integrations**.

3. Build and install:

   ```powershell
   gradle :app:assembleDebug
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   adb shell pm grant dev.jude.assistant android.permission.RECORD_AUDIO
   adb logcat -s JUDE:*
   ```

4. Enable notification and DND access in **Settings → Action permissions** if you use those
   actions. Contact, phone, and calendar permissions are requested there as well. SMS inbox access
   needs the restricted `READ_SMS` grant: the same screen can apply it through Shizuku (wireless
   debugging) or copy the `adb shell pm grant …` command. Without it Jude only reads texts captured
   from notifications.

## Pattern gates

`bash scripts/check-patterns.sh` is the text ratchet and stays authoritative. Four of its gates also
exist as AST patterns in `patterns/`, run by the `io.github.gojogs.patterns` Gradle plugin:

```powershell
gradle :app:patternsCheck
```

The plugin and analyzer artifacts are a `0.3.0-SNAPSHOT` set vendored under `vendor/maven`, so a
fresh clone and CI resolve them with no package-registry credentials. Refresh the vendored copy from
the `kotlin-patterns` repository when the analyzer version changes.

`app/build.gradle.kts` sets `allowFindings = true`, so the task reports and succeeds; a host error
still fails it. CI runs the task after the tests to exercise the analyzer, and the text ratchet stays
authoritative until every reported site is resolved.

The analyzer caches per-file facts in the per-user cache directory, and CI restores it with
`actions/cache`: a run only resolves files whose content, classpath or analyzer version changed.

## Verification gates

`gradle verify` runs every blocking check: the three test suites, `:app:lintDebug`, and detekt for
`:app`, `:server`, and `:contracts`. Gradle stops at the first failing task, so run it with
`--continue` to see every gate's result in one pass.

detekt reads `config/detekt/detekt.yml` and fails on every finding; nothing is baselined or
suppressed. Console output is the finding list, and each module also writes
`build/reports/detekt/<module>.{html,sarif}`. Formatting rules stay off: adopting them means
reformatting the tree in one mechanical change, not mixing it into other work.

The tree does not pass these gates yet. The failing list — detekt findings plus the lint errors in
`app/` — is the backlog, and it has to shrink, never grow.

CI additionally builds the release APK (`:app:assembleRelease`, the only variant with R8 and
resource shrinking) and the backend image (`docker build -f backend/Dockerfile .`).
