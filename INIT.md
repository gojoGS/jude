# Jude: Open Android Personal Voice Assistant

## 1\. Vision

Build an open, extensible, AI-powered personal voice assistant for Android that can serve as an alternative to Google Gemini / Google Assistant.

The assistant should provide a natural, hands-free voice interaction experience while being capable of interacting with Android system functionality and external services such as Spotify and Google Workspace.

The core reasoning and orchestration should be powered by OpenCode, allowing the assistant to leverage different LLM providers, existing OpenCode capabilities, custom tools, and MCP integrations.

The goal is not simply to build another voice-enabled chatbot. It is to build a personal assistant that can reliably understand intentions, execute actions across applications and services, and maintain conversational context.

## 2\. Core requirements

### 2.1 Android-native integration

The assistant should integrate as closely as reasonably possible with Android's native assistant infrastructure.

Desired capabilities:

- Be selectable as the device's default digital assistant.
- Support hands-free activation through a configurable wake word (e.g. "Hey OpenCode").
- Support push-to-talk as an alternative activation mechanism.
- Operate reliably in the background within Android's permission and lifecycle restrictions.
- Provide spoken responses using text-to-speech.
- Support native Android interactions, including launching applications, accessing device information, creating alarms and managing notifications.
- Have an appropriate assistant UI, but avoid making the UI the primary focus of the project.

Investigate Android's VoiceInteractionService, VoiceInteractionSessionService, VoiceInteractionSession and hardware-assisted hotword detection APIs.

The application should not require root access or a modified Android OS.

### 2.2 Voice processing

Voice interaction must be reliable and feel natural.

Requirements:

- Reliable wake-word detection.
- Accurate speech-to-text transcription.
- Support for English and Hungarian, including language switching where practical.
- Proper voice activity detection and end-of-utterance detection.
- Avoid prematurely cutting off the user's speech.
- Support longer utterances and natural pauses.
- Streaming transcription and responses where possible.
- Local processing for wake-word detection, and preferably VAD, to minimize latency and network usage.

Investigate available technologies, including Android SpeechRecognizer, Whisper-based transcription, sherpa-onnx and openWakeWord.

Do not assume that Android's standard speech recognition service is suitable for continuous listening.

### 2.3 OpenCode integration

OpenCode should be the central agent runtime responsible for reasoning, tool selection and orchestration.

Preferred architecture:

- Run OpenCode on a separate machine, such as a homelab server.
- Connect the Android application to the OpenCode backend over a secure connection, preferably Tailscale.
- Use OpenCode's existing session and conversation management capabilities.
- Support configurable LLM providers.
- Expose external integrations through MCP servers and custom tools.
- Maintain persistent conversational context across interactions.

The Android application should not implement its own agent framework or duplicate functionality already provided by OpenCode.

The Android client should primarily handle voice input/output, native Android functionality, and communication with the backend.

### 2.4 External service integrations

The assistant should be extensible through well-defined integrations.

Initial priorities:

**Spotify**

- Search for artists, albums, tracks and playlists.
- Start playback of explicitly identified tracks, albums and playlists.
- Pause, resume, skip and control playback.
- Inspect currently playing media and playback context.
- Access relevant library and playlist information where permitted.
- Support Spotify Connect where possible.

Investigate the official Spotify Android App Remote SDK and Spotify Web API. Prefer official interfaces over undocumented APIs or reverse engineering.

**Google services**

- Google Calendar: search, create, update and delete events.
- Gmail: search, read, create drafts and send messages.
- Google Contacts: search and retrieve contacts.
- Google Drive: search and retrieve files.

Use official Google APIs and OAuth authentication with appropriately scoped permissions.

Additional integrations should be possible without modifying the core assistant.

### 2.5 Android system integrations

Provide a dedicated integration layer for Android functionality.

Potential capabilities:

- Launch applications.
- Read battery and device information.
- Read current media playback state.
- Control volume.
- Create alarms and reminders.
- Create notifications.
- Retrieve location, subject to permission.
- Open URLs and navigate to specific applications.
- Interact with supported Android intents.

Investigate which capabilities are available to an ordinary application and which require default-assistant privileges or additional permissions.

### 2.6 Reliability and action execution

Reliability is a fundamental requirement.

The assistant must not merely produce plausible responses. It must execute requested actions correctly and report their actual outcomes.

Design a structured action-execution layer between the agent and external integrations.

Principles:

- Separate intent interpretation, resource resolution and action execution.
- Use structured tool arguments rather than relying on ambiguous natural-language instructions.
- Resolve entities explicitly before executing actions.
- Never silently substitute an unrelated resource when a search produces unexpected results.
- Verify the outcome of important actions when the integration supports it.
- Never claim an action succeeded without confirmation.
- Ask for clarification when the intended action or target is ambiguous.
- Require explicit confirmation for sensitive, destructive or externally visible actions.
- Maintain an execution history for debugging and auditing.

For example, a request to play an artist's latest album should result in an explicit Spotify search, album resolution, playback request and verification of the resulting player state.

## 3\. High-level architecture

The preferred conceptual architecture consists of four layers.

### Android client

- Native Android application, preferably Kotlin.
- Voice activation and audio capture.
- Speech recognition and voice activity detection.
- Text-to-speech.
- Assistant UI.
- Android system integrations.
- Spotify App Remote integration.
- Secure communication with the backend.

### Agent backend

- OpenCode server.
- Session and conversation management.
- LLM inference through configurable providers.
- Tool orchestration.
- MCP client integrations.

### Integration layer

- Spotify integration.
- Google services integrations.
- Android-specific RPC/tool interface.
- Additional external service integrations.
- Structured action execution and result verification.

### Infrastructure

- Self-hosted backend where practical.
- Tailscale for secure remote connectivity.
- Persistent storage for assistant-specific configuration and execution history.
- Appropriate credential and OAuth token management.

This is a conceptual architecture, not a mandate to implement every component as a separate service. Prefer simplicity and avoid unnecessary infrastructure.

## 4\. Development roadmap

The project should be delivered incrementally. Each phase should result in a testable capability.

### Phase 0: Technical investigation and feasibility spikes

Before committing to the architecture, investigate the following:

1. Android default-assistant integration:
   - Can a third-party application implement VoiceInteractionService on the target Android versions?
   - What lifecycle and background execution guarantees are available?
   - What restrictions apply to third-party wake-word detection?
   - Is hardware-assisted hotword detection accessible on the target device?
2. Wake-word detection:
   - Compare openWakeWord, Porcupine and sherpa-onnx.
   - Investigate Android compatibility, resource consumption and licensing.
   - Determine whether continuous microphone access is practical without root.
3. Speech recognition:
   - Compare Android SpeechRecognizer, Whisper and sherpa-onnx.
   - Evaluate English and Hungarian transcription accuracy.
   - Investigate streaming transcription and end-of-utterance detection.
4. OpenCode integration:
   - Investigate the OpenCode server API.
   - Determine how sessions, streaming responses and tool execution can be managed remotely.
   - Establish a suitable communication protocol between Android and OpenCode.
5. Spotify:
   - Validate the official Android App Remote SDK.
   - Investigate authentication, playback control and Spotify Connect.
   - Verify current API availability and developer access requirements.
6. Google services:
   - Investigate OAuth authentication and scope requirements.
   - Identify suitable existing MCP implementations versus custom integrations.

Deliverable: a technical feasibility report, identified limitations and an agreed initial architecture.

### Phase 1: Minimal Android voice client

Build the initial Android application.

Implement:

- Basic application structure.
- Push-to-talk interaction.
- Speech-to-text.
- Text-to-speech.
- Basic conversational UI.
- Communication with a configurable backend endpoint.

Initially, use a simple speech interaction flow. Do not implement continuous listening or wake-word detection yet.

Deliverable: a working Android application capable of sending spoken requests to a backend and speaking the response.

### Phase 2: OpenCode backend integration

Integrate the Android application with OpenCode.

Implement:

- Secure backend connectivity.
- OpenCode session creation and management.
- Sending user messages.
- Streaming agent responses where supported.
- Maintaining conversation context across interactions.
- Handling tool execution results and errors.
- Connection failure and retry handling.

Deliverable: a functional voice interface to OpenCode.

### Phase 3: Spotify integration

Implement the first complete external service integration.

Implement:

- Spotify authentication and connection.
- Search functionality.
- Track, album, artist and playlist resolution.
- Playback controls.
- Current playback information.
- Playback-state verification.

Expose these capabilities as structured tools accessible to OpenCode.

Deliverable: reliable voice-controlled Spotify playback.

### Phase 4: Action execution framework

Establish a reusable framework for integrations and actions.

Implement:

- Structured tool definitions.
- Entity and resource resolution.
- Execution policies.
- Confirmation requirements.
- Result verification.
- Error handling.
- Execution history.

This framework should be reusable by Spotify, Google services and Android integrations.

Deliverable: a consistent and reliable execution model for all assistant actions.

### Phase 5: Google services

Implement Google integrations incrementally.

Suggested order:

1. Google Calendar.
2. Gmail.
3. Google Contacts.
4. Google Drive.

Implement OAuth authentication, token refresh, scoped permissions and appropriate MCP/tool interfaces.

Deliverable: an assistant capable of performing useful operations across the Google ecosystem.

### Phase 6: Android system integration

Implement native Android capabilities.

Prioritize:

- Application launching.
- Battery and device information.
- Volume control.
- Alarms and reminders.
- Notifications.
- Location.
- Supported system intents.

Investigate and implement the necessary default-assistant permissions and APIs.

Deliverable: an assistant that can perform useful operations on the phone itself.

### Phase 7: Default assistant and hands-free activation

Once the basic assistant is functional, implement deep Android integration.

Implement:

- VoiceInteractionService.
- VoiceInteractionSessionService.
- VoiceInteractionSession.
- Default digital assistant registration and selection.
- Wake-word detection.
- Microphone lifecycle management.
- Background operation within Android restrictions.
- Hardware-assisted hotword detection where available.
- Fallback to software wake-word detection.

Deliverable: an assistant that can be activated hands-free through a custom wake word and behaves as a native Android assistant.

### Phase 8: Refinement and extensibility

Improve the overall experience.

Potential work:

- Better conversational context management.
- Interruption and cancellation support.
- Streaming spoken responses.
- More natural turn-taking.
- Configurable voice and wake word.
- Additional MCP integrations.
- Scheduled and proactive tasks.
- Offline functionality where practical.
- Improved diagnostics and observability.

Deliverable: a stable, extensible personal voice assistant.

## 5\. Non-goals and constraints

- Do not build a new LLM or agent framework.
- Do not replace OpenCode as the primary reasoning runtime.
- Do not require root access or a custom Android ROM.
- Do not rely on undocumented APIs or reverse engineering when official interfaces exist.
- Do not attempt to implement every integration simultaneously.
- Do not over-engineer the backend into numerous microservices.
- Do not prioritize UI polish over voice interaction, integrations and reliability.
- Do not assume that every Google Assistant capability is available to third-party applications.

Prefer native Android technologies and official service APIs.

## 6\. Working methodology

The implementation should be driven by incremental, independently verifiable milestones.

For each phase:

1. Investigate relevant APIs, libraries and constraints.
2. Identify uncertainties and conduct small technical spikes where appropriate.
3. Document architectural decisions and trade-offs.
4. Implement the smallest working version.
5. Verify the functionality on a real Android device.
6. Document limitations and remaining work.
7. Proceed to the next phase only when the current milestone is sufficiently validated.

Do not prematurely implement later phases based on unverified assumptions.

Maintain a project roadmap and architecture decision records as the project evolves.

## 7\. Definition of success

The project is successful when:

- The user can activate the assistant hands-free using a custom wake word.
- The assistant reliably understands spoken English and Hungarian.
- The assistant can maintain a natural conversation across multiple interactions.
- The assistant can perform real operations on Android.
- The assistant can search and control Spotify accurately.
- The assistant can interact with Google Calendar, Gmail and other integrated services.
- Actions are executed through explicit, structured interfaces and their outcomes are verified.
- The assistant can use different LLM providers through OpenCode.
- The system remains extensible without requiring changes to the core application for every new service integration.

The ultimate objective is to have a self-hostable, extensible and reliable personal Android assistant that provides the convenience of Google Assistant while offering substantially more control over its architecture, integrations, models and behavior.
