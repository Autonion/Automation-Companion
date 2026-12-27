# Automation Companion project overview

Automation Companion is the Android app in the Autonion ecosystem. The Gradle build contains one application module, `:app`. Features are Kotlin packages inside that module. Android flows execute on the phone, while commands for a paired Windows Desktop Agent cross a WebSocket connection and execute on the PC. [Feature guide](features.md) · [Build instructions](getting-started.md#build-from-source)

## Source map

The Android package root is [`app/src/main/java/com/autonion/automationcompanion/`](../app/src/main/java/com/autonion/automationcompanion). Paths beginning with `core/`, `ui/`, `automation/` or `features/` below are relative to that package.

| Start here | Responsibility |
| --- | --- |
| `MainActivity.kt`, `AutomationCompanionApplication.kt` | Start the Compose UI, initialize Wi-Fi monitoring and the mobile extension bridge, handle Play integrations and request recovery of saved system automations. |
| `ui/HomeScreen.kt`, `ui/AppNavHost.kt` | Adaptive home layouts, first-launch navigation, feature destinations, settings and the Omni-Chat scaffold. Several destinations launch activities for editors or Android permission prompts. |
| `AccessibilityRouter.kt`, `features/gesture_recording_playback/` | Share the connected accessibility service with registered features. The gesture package owns the service, overlay controls, coordinate actions and presets. |
| `features/flow_automation/` | Assisted recording, graph models, persistence and import/export, canvas editor, foreground execution service, traversal and per-node executors. Also contains the desktop flow protocol and manager. |
| `features/screen_understanding_ml/`, `features/visual_trigger/` | Screen recognition and OCR presets, capture editors and replay. Visual Triggers owns region configuration and image-match sessions. |
| `core/vision/` | Capture geometry, projection consent, moving-tap prediction and the Kotlin bridge to the native matcher. |
| `features/omni_chatbot/`, `features/nlu/` | Chat UI and history, guided walkthroughs, FAQ and knowledge retrieval, intent classification and entity extraction. |
| `features/semantic_automation/`, `features/agent_core/` | Recorder entry activity, inference backends, model management and the mobile browser bridge. `agent_core/models/` defines agent request, limit and result payloads. |
| `features/cross_device_automation/` | Device discovery, pairing, connection state, event rules, clipboard sync, hardware remote and the Devices, Rules, Flows and Ask screens. |
| `features/system_context_automation/`, `automation/actions/` | Location, battery, time, Wi-Fi and foreground-app triggers. The shared action package provides configuration UI, serializable types, validation and the delayed-notification receiver. |
| `features/automation_debugger/`, `features/settings/`, `core/backup/` | Execution log viewer, excluded-app and backup screens, archive creation, validation and restore. `core/settings/`, `core/onboarding/`, `core/age_signals/` and `core/update/` hold the related platform state and integrations. |

Outside the Kotlin tree, [app assets](../app/src/main/assets) contain the action predictor, YOLOv11s detector, MiniLM and tokenizers. The [knowledge directory](../app/src/main/assets/knowledge) supplies both Markdown guides and the FAQ JSON read by chat. [Native C++ sources](../app/src/main/cpp) build `vision_engine` with the [bundled OpenCV SDK](../app/src/main/opencv). The [manifest](../app/src/main/AndroidManifest.xml) declares activities, services, receivers and platform permissions.

## How execution works

### System trigger to action

The configuration screen uses `ActionPicker` and `ActionBuilder` to turn user selections into serializable `AutomationAction` values. A Room `Slot` stores the trigger settings and actions together. A receiver, monitor or accessibility event identifies a candidate slot. `SlotExecutor` rechecks and claims eligible non-location slots. `LocationTriggerEvaluator` handles location and schedule eligibility. `SendHelper` applies the actions with permission checks. To trace a time-of-day notification, start in the time receiver and follow the slot ID through to action execution. [Time-of-day receiver](../app/src/main/java/com/autonion/automationcompanion/features/system_context_automation/timeofday/engine/TimeOfDayReceiver.kt) · [Slot executor](../app/src/main/java/com/autonion/automationcompanion/features/system_context_automation/shared/executor/SlotExecutor.kt) · [Action execution](../app/src/main/java/com/autonion/automationcompanion/features/system_context_automation/location/helpers/SendHelper.kt)

### Flow editor to runtime

Semantic Automation moved into Flow Builder. Home opens the graph editor through the flow list. The compatibility route and supported Omni-Chat requests open `GuidedFlowEditor`. The internal `semantic_automation` package and route names remain for these entry points and model settings. [User guide](features.md#record-with-assistance)

`RecorderSetup` collects the selected assistant, app and insertion point. `RecorderOverlay` handles review and explicit approval. `ScreenLesson` records demonstrations, including a bounded watch before a following step. The editor checkpoints approved edits through `FlowRepository`. `FlowDrafts` presents existing checkpoints without renaming the graphs. Recording can use model suggestions. The replay engine follows configured nodes and edges.

`FlowRepository` saves a `FlowGraph` containing nodes, edges and their configuration. When a user presses Play, reachable image-match or pixel-based recognition nodes require a MediaProjection session. A UI Attribute node uses the accessibility tree. `FlowExecutionService` hosts the run, node executors perform each step, and `FlowContext` carries results to downstream nodes and edge conditions. The traversal code handles repeats, failure paths and completion. [Graph models](../app/src/main/java/com/autonion/automationcompanion/features/flow_automation/model) · [Execution engine](../app/src/main/java/com/autonion/automationcompanion/features/flow_automation/engine)

### Chat, inference and device routing

`OmniChatbotViewModel` receives the prompt. `IntentClassifier` applies local patterns and MiniLM embedding comparisons. The resulting intent selects direct input, a timer, the assisted recorder, the desktop, or a help response. For help, `FAQRepository` supplies static answers and `KnowledgeStore` retrieves passages from the bundled guides. For Android tasks, `GuidedFlowEditor` opens the recorder with the prompt. `RecorderAssistant` proposes steps and `RecorderOverlay` collects approvals. `FlowExecutionService` replays the resulting graph locally. Browser DOM observations can arrive through `ExtensionBridgeServer` on port 54321. [Chat dispatch](../app/src/main/java/com/autonion/automationcompanion/features/omni_chatbot/OmniChatbotViewModel.kt) · [Assisted recorder](../app/src/main/java/com/autonion/automationcompanion/features/flow_automation/recorder)

For PC tasks, `HostManager` discovers `_myautomation._tcp` using Android NSD (mDNS). `NetworkingManager` opens `/automation` over WSS on the signed-in Agent. The user checks the certificate code before PIN pairing. Android 1.2.0 learns the Windows unlock helper’s separate TLS certificate fingerprint and credential from the paired, signed-in Agent 2.1.0. The helper accepts verified unlock requests and has no clipboard, remote key or Ollama access. `DesktopFlowManager` associates flow lists and execution updates with the connected device. The UI uses the authenticated connection mode to distinguish the full Agent from the pre-login helper. [Discovery](../app/src/main/java/com/autonion/automationcompanion/features/cross_device_automation/host_management/HostManager.kt) · [Networking](../app/src/main/java/com/autonion/automationcompanion/features/cross_device_automation/networking/NetworkingManager.kt) · [Desktop flows](../app/src/main/java/com/autonion/automationcompanion/features/flow_automation/data/DesktopFlowManager.kt)

## Persistence and compatibility

| Data | Storage and behavior |
| --- | --- |
| System slots, execution logs, chat sessions and messages | Room database `locauto.db`. Its definition and migrations live under `features/system_context_automation/location/data/db/`. Both chat and the debugger use this database. |
| Gesture, vision and screen-recognition presets, Android flow graphs | Feature-owned files in app storage. Flow ZIP exports contain `flow.json` and referenced images under `assets/`. The importer also reads legacy plain JSON. |
| Full-app backup selections | `core/backup/` snapshots selected data and referenced images, makes paths portable, and merges supported records on import. Restoring a database can restore chat history and execution logs along with system presets. |
| Device pairing, cloud credentials and preferences | Device trust and cloud settings use separate preference stores. Cloud settings require Keystore-backed encrypted preferences. On opening, `SecurePrefsHelper` migrates legacy plain entries without mixing them with an existing encrypted configuration. Device pairing has its own private-preference fallback. The backup format omits these stores and downloaded language models. |
| Cross-device automation rules | `InMemoryRuleRepository` keeps Android-side rules for the lifetime of the process. |
| Video tutorials | [TutorialRepository](../app/src/main/java/com/autonion/automationcompanion/core/tutorials/TutorialRepository.kt) merges the bundled links with a validated local cache and checks GitHub Pages on foreground resumes. Settings, feature buttons and What’s new share the same catalog. [Publishing and rollback](tutorials.md) |

When changing a stored model or a cross-device payload, check the serialized field names and the consumers of older data. JVM and device tests include coverage for serialization, backup compatibility, capture geometry and flow execution. [Room database](../app/src/main/java/com/autonion/automationcompanion/features/system_context_automation/location/data/db/AppDatabase.kt) · [Backup implementation](../app/src/main/java/com/autonion/automationcompanion/core/backup) · [JVM tests](../app/src/test) · [Device tests](../app/src/androidTest)

## Build and maintenance

- **UI and data.** Kotlin, Compose/Material 3, Navigation Compose, coroutines and Room with KSP. JSON formats use kotlinx.serialization and Gson.
- **Recognition and inference.** LiteRT/TensorFlow Lite, ML Kit OCR, ONNX Runtime, llama.cpp for GGUF and MediaPipe GenAI for legacy on-device models. The cloud client uses OkHttp with HTTPS and redirects disabled for authenticated requests. Debug builds permit HTTP to `127.0.0.1` for fixtures. Ollama uses HTTPS with the paired Agent’s certificate and an in-memory session token, or a manually selected HTTPS host with platform trust. The Agent forwards only model lookup and chat to local Ollama.
- **Platform and native code.** Google Play Services Location, Play Age Signals and in-app updates, Android NSD, OkHttp WebSockets and Java-WebSocket. CMake builds the C++17 matcher with OpenCV and 16 KB linker page alignment.
- **Build versions and release checks.** The app build script and version catalog specify the SDK and dependency versions. Release builds enable R8 minification and resource shrinking. Keep the mapping for the same release artifact when running the verifier. [App build](../app/build.gradle.kts) · [Version catalog](../gradle/libs.versions.toml) · [Release smoke check](../tools/release-smoke/README.md) · [Cross-device regression runner](../tools/cross_device_regression/README.md)

When updating the feature catalog, follow the destination from Home to its editor and executor. The standalone routes for Conditional Flows, Multi-App Workflow Pipeline, Dynamic UI Path Recording, Emergency Trigger, Automation Profile Learning and the older App Specific destination display placeholders. Conditional edges are implemented in Flow Builder, and the working app open/close trigger is under System Context. [Navigation](../app/src/main/java/com/autonion/automationcompanion/ui/AppNavHost.kt) · [Feature guide](features.md)

For the original rationale behind shared actions, see the [refactoring notes](../ARCHITECTURE_REFACTORING.md) and [action quick reference](../ACTIONS_QUICK_REFERENCE.md).
