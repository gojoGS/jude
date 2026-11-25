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
   Copy-Item server/config.example.json server/config.json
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
     "githubToken": ""
   }
   ```

   `token` is required and is the phone's shared secret. `workspace` defaults to
   `server/workspace`, which contains the `jude` agent and both loopback MCP endpoints. If you
   change `mcpPort` or `feedbackMcpPort`, update `server/workspace/opencode.json` too.
   `attachmentsDir` and `databaseFile` default under `server/`.

2. Configure the agent model in `server/workspace/opencode.json` if you do not use
   `opencode-go/deepseek-v4.1-flash`.

3. Provide the Soniox long-lived key, either as `SONIOX_API_KEY` or in the repo-root
   `local.properties`:

   ```properties
   soniox.apiKey=...
   ```

4. Optional: GitHub issue feedback. Create a fine-grained token with **Issues: write** for
   `feedbackRepo`, then set `GITHUB_TOKEN` or `githubToken`. Leave it empty to disable the tool.

5. Optional: Google Workspace. Add the `google-workspace` MCP server (`uvx workspace-mcp`) to your
   global OpenCode config. Writes stay denied except the allowlist in
   `server/workspace/opencode.json`.

6. Start the backend:

   ```powershell
   gradle :server:run
   ```

   `GET http://<bind>:8787/health` is unauthenticated. `opencode`, `events`, and `tools` should
   become true once OpenCode and the MCP catalogs connect.

Allow inbound TCP 8787 in the host firewall.

## App setup

1. Create `local.properties` in the repo root:

   ```properties
   sdk.dir=C\:\\Users\\<user>\\AppData\\Local\\Android\\Sdk
   backend.url=http://<backend-host>:8787
   backend.token=<same token as server/config.json>
   soniox.apiKey=...
   spotify.clientId=...
   ```

   `spotify.clientId` is optional. `soniox.apiKey` is read by the backend, not the app.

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
   actions. Contact and phone permissions are requested there as well. SMS inbox access needs the
   restricted `READ_SMS` grant: the same screen can apply it through Shizuku (wireless debugging) or
   copy the `adb shell pm grant …` command. Without it Jude only reads texts captured from
   notifications.

## Pattern gates

`bash scripts/check-patterns.sh` is the text ratchet and stays authoritative. Four of its gates also
exist as AST patterns in `patterns/`, run by the `io.github.gojogs.patterns` Gradle plugin:

```powershell
gradle :app:patternsCheck
```

The plugin and analyzer artifacts are a `0.3.0-SNAPSHOT` set that must be in Maven Local; build them
from the `kotlin-patterns` repository with `gradle publishToMavenLocal` first.

`app/build.gradle.kts` sets `allowFindings = true`, so the task reports and succeeds; a host error
still fails it. CI runs the task after the tests to exercise the analyzer, and the text ratchet stays
authoritative until every reported site is resolved.

The analyzer caches per-file facts in the per-user cache directory, and CI restores it with
`actions/cache`: a run only resolves files whose content, classpath or analyzer version changed.
