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
     "githubToken": ""
   }
   ```

   `token` is required and is the phone's shared secret. `workspace` defaults to
   `config/workspace`, which contains the `jude` agent and both loopback MCP endpoints. If you
   change `mcpPort` or `feedbackMcpPort`, update `config/workspace/opencode.json` too.
   `attachmentsDir` and `databaseFile` default under `config/`.

2. The agent model and tool-step limit default to `config/workspace/opencode.json`. They can also
   be changed from **Settings → Model & limits** in the app: the model override is stored in
   `config/settings.json` and applies to the next turn, and the step limit is written back to the
   workspace config for new sessions.

3. Provide the Soniox long-lived key, either as `SONIOX_API_KEY` or in the repo-root
   `local.properties`:

   ```properties
   soniox.apiKey=...
   ```

4. Optional: GitHub issue feedback. Create a fine-grained token with **Issues: write** for
   `feedbackRepo`, then set `GITHUB_TOKEN` or `githubToken`. Leave it empty to disable the tool.

5. Optional: Google Workspace. Add the `google-workspace` MCP server (`uvx workspace-mcp`) to your
   global OpenCode config. Writes stay denied except the allowlist in
   `config/workspace/opencode.json`.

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
   backend.token=<same token as config/config.json>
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
