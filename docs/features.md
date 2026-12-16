# Automation Companion feature guide

Use **Gesture Recording** for controls that stay in the same place, **UI Recognition AI** for controls you can identify by label or text, and **Visual Triggers** for targets you can identify by appearance. **Flow Builder** combines those techniques with branching and text input. To start from a device event such as arriving at a place or joining Wi-Fi, open **System Context**.

## Gesture Recording

Create a named preset and use the floating editor over the target app. Place click, long-click and swipe markers, adjust their delays and durations, and set the replay count. The overlay has play, stop and restart controls. Replay uses screen coordinates, so a layout or orientation change can move a control away from its recorded position. Text entry is available through Flow Builder’s **Input** node.

## UI Recognition AI

Open **UI Recognition AI** and add a preset. Capture the target screen, review detected elements and recognized text in the editor, then select the targets and actions in execution order. The detector combines the bundled YOLOv11s model with Android accessibility attributes. Text recognition uses ML Kit. Matching can use label, text and relative position when a control moves between capture and replay.

Choose **Wait** if the next required target must appear before the sequence can proceed. Choose **Skip** if the preset should continue past missing targets. In a flow, the **Screen Understanding** node offers three ways to look for a target at runtime.

| Node mode | What it reads | When to use it |
| --- | --- | --- |
| Elements | Object detections from a captured frame, augmented with accessibility information | Locate a control by its appearance, label and position. |
| UI Attribute | The live accessibility tree | Find an exposed control by its attributes. This mode can run without screen-capture permission. |
| OCR | Text recognized in a captured frame | Find visible words in rendered content. When replaying a captured text step, the executor can also look in the accessibility tree. |

## Visual Triggers

Capture a screenshot and draw a region around each image you want to match. Each region has its own match threshold and can have a separate search area. Assign a tap, long press or directional scroll to the match.

- **React to matches** acts as targets appear. Deliver taps one at a time or concurrently when two controls must be pressed together. For moving targets, the **Rotating** option estimates where the target will be when the tap lands. You can adjust the prediction lead.
- **Follow a sequence** looks for the regions in order. Choose **Wait** or **Skip** to control what happens when the next target is missing.

The native OpenCV matcher also supports **Image Match** in Flow Builder.

## Flow Builder

A flow starts at **Start**. Drag connections between nodes, pinch to zoom and use the minimap to navigate larger graphs. Use a named context value to pass data between steps, such as text read from the clipboard or the result of an image search.

| Node | Purpose |
| --- | --- |
| Start | Set the entry point and optionally choose an app to launch. |
| Gesture | Replay configured taps, swipes or long presses. |
| Image Match | Find a captured template or use a configured visual preset. |
| Screen Understanding | Find elements, accessibility attributes or text. |
| Delay | Pause before the next step. |
| Launch App | Open a selected Android app. |
| Repeat | Repeat a branch a fixed number of times or use **Repeat Forever**. |
| Clipboard | Read text into the flow or write text to the clipboard. |
| Input | Enter fixed text, a context value or clipboard text into an editable field. Optionally submit it. |

Select a **connection** to edit its condition. A missing-target branch runs when a check completes without a match. A denied capture or ambiguous recorded target stops the flow. A one-time delay waits once. Select **Retry once**, enter a retry count, or choose **Retry until found or stopped (∞)** for an open-ended search. Use **Stop** to end it manually.

Flow exports can include screenshots and image crops in the ZIP file. Check the contents before sharing. Import also accepts older plain-JSON flows. For a collection of flows and other app data, use **Backup & Restore**.

## System Context

Each saved automation, called a *slot* in the code, pairs a trigger with one or more actions. You can enable or pause it from its list.

| Trigger | What you configure |
| --- | --- |
| Location-Based | Coordinates and radius, active days, a local-time window and an optional reminder before the window opens. Enter coordinates directly or use the web map picker. |
| Time of Day | A local clock time, once or daily. Android can deliver the alarm later when exact alarm access is unavailable. |
| Battery Level | A percentage at or above, or at or below, a threshold. It can fire again after the level leaves the range and returns. |
| Wi-Fi Connectivity | A connect or disconnect event. For a connection, you can filter by network name (SSID). Leave the SSID empty for disconnections. |
| App Specific | A selected app entering or leaving the foreground. “Close” here means switching away from the app. |

Location slots check both geofence presence and the active time window. A slot can fire while you are already inside when the window starts. Autonion restores registrations after a reboot, a clock or time-zone change, or an app update.

The action picker supports ten action types. You can send an SMS, change ring/media/alarm volume and ringer mode, set brightness, toggle Do Not Disturb, toggle auto-rotate, set screen timeout, keep the screen awake, launch an app or open its info page, show a notification (including a delayed reminder), and request Battery Saver. Android can deny the Battery Saver setting on ordinary devices. [Feature permissions](getting-started.md#permissions-by-feature)

## Omni-Chat and Semantic Automation

Open the floating Omni-Chat button on **Home**. The **FAQ** tab works offline. Chat offers contextual suggestions, guided walkthroughs and locally saved history. Choose an AI provider in Omni-Chat settings or from **Assistant settings** in the recorder.

The on-device intent classifier uses command patterns, MiniLM embeddings and checks for actionable language. It routes a request to direct actions, a repeating timer, the assisted recorder, a paired desktop, or help. Responses identify their source, including FAQ, Knowledge, Chat and system messages. Knowledge answers can draw on passages retrieved from the bundled Android and desktop guides. The `/android` and `/desktop` prefixes select a device explicitly.

**Semantic Automation** opens **Record with assistance** in Flow Builder on Android 14 and later. Describe the task or choose manual recording. Approve the app launch, review each highlighted control and choose a UI element or an image. Save each step on its own or approve trying it on the device. If the recorder suggests the wrong target, rescan or choose it manually. Review the graph before you run it. [Guided example](getting-started.md#record-a-guided-flow)

For example, after selecting a thumbnail, choose **Add condition** and describe “On image not found, open Notes”. Confirm the destination app. The Missing path opens Notes only if the thumbnail is absent. Adjust the search area and wait time if results move or load slowly.

With a server or cloud model, your request, custom condition and a shortlist of visible control labels, roles, positions and IDs may be sent to the selected endpoint. The recorder processes images locally. Saved graphs replay without calling the model.

| Inference mode | Where it runs |
| --- | --- |
| On-Device SLM | A compatible model imported onto the phone. GGUF uses llama.cpp. Legacy MediaPipe `.bin` and `.task` models are also supported. |
| Server LLM | An Ollama instance reachable from the phone, using a model installed on that host. |
| Cloud API | The selected provider receives the prompt and relevant context. Presets cover OpenAI, Google Gemini, Groq, DeepSeek, Mistral AI, Together AI, OpenRouter and Ollama Cloud. A custom OpenAI-compatible endpoint is also available. |

Assisted recording uses visible Android controls and images, including in browsers. The [Android browser extension](https://github.com/Autonion/Autonion-Android-Extension) is a separate integration. [AI setup](getting-started.md#connect-an-ai-engine)

## Cross-Device Sync

The phone discovers the Windows Desktop Agent on the LAN and pairs using a six-digit PIN. Paired devices can reconnect and can be unpaired from **Devices**. The remaining tabs depend on which desktop component is connected.

| Tab or control | What it does |
| --- | --- |
| Devices | Select a discovered PC and manage its pairing. Enable optional two-way text clipboard sync. It starts off and follows the app across screens once enabled. |
| Rules | With the full Agent connected, define event/action rules. The Android rule list is held in memory for the current app process. |
| Flows | Browse saved desktop flows, start or stop a run, and follow step updates. A previously paired Windows pre-login helper can expose configured unlock flows while the full Agent is unavailable. |
| Ask | Send a desktop command and follow its replies. Supported results offer **Save as Flow** on the PC. |
| Hardware Remote | Map single taps, double taps and long presses of Volume Up or Down to desktop keys, such as the arrow keys for advancing slides. A foreground service supports screen-off operation. |

Desktop flows are authored in the Windows Agent. Browser tasks on the PC can use its Chrome/Edge extension. [Desktop Agent](https://github.com/Autonion/Autonion-Agent) · [Desktop browser extension](https://github.com/Autonion/Autonion-Extension) · [Bundled desktop guide](../app/src/main/assets/knowledge/desktop_agent_guide.md)

## Debugger, backup and settings

- **Debugger** groups runtime logs by feature. Filter by level and expand an entry to see its time, source, message and any recorded metadata.
- **Backup & Restore** exports selected gesture, vision and screen-recognition presets, flows, images, excluded apps, and the database containing system presets, chat history and logs. Referenced images travel with selected presets and flows. You can encrypt the archive with a password. Restore merges data and reports skipped items or missing captures. On a new phone, set up models, credentials, pairings and Android permissions separately.
- **Excluded Apps** pauses accessibility automation for selected apps. **Strict Security Mode** disables the service when an excluded app opens and requires re-enabling it in Android Settings. **Banking Mode** lets you disable the automation service component yourself.
- First-launch onboarding, feature tips, **What’s New** and guided walkthroughs help you find the controls. Home adapts to phone and tablet widths. The app also integrates Google Play in-app updates and shows available Play age/supervision status under **Age & Compliance**.

[Android app guide](../app/src/main/assets/knowledge/android_app_guide.md) · [Privacy policy](../PRIVACY_POLICY.md) · [Project overview](PROJECT_OVERVIEW.md)
