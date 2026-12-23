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

### Record with assistance

**Flow Builder** supports manual editing and playback on Android 7.0 and newer. **Semantic Automation** has moved into Flow Builder as **Record with assistance**. Recording and replaying assisted steps require Android 11 or newer. Open a flow and tap **Trace** in the editor toolbar, or review a supported request from Omni-Chat.

| Starting point | What you control |
| --- | --- |
| **Ask assistant** | Describe a specific task. Review the app and suggested steps, confirm the launch and check each proposed target. Use **Retry search** to rescan or point out the right control. |
| **Show me on screen** | Navigate to a screen and point to a target, then describe or choose the action. Save the step and use **Add next step** to keep recording. |
| **Choose an app manually** | Pick an installed app and configure the target without a model. |

The point picker consumes your touch without activating the app. In guided review, **tapping a highlight that offers to save and tap performs a real action**. Review any text and destination before trying a step. Choosing **Screen Understanding** stores identifying attributes. **Image Match** stores a crop and uses screen capture.

A watch that runs until stopped needs a finite tap limit before you can append another action. A retry on a missing image is different. You can keep checking until the target is found, then continue. The recorder asks for a count if you specify an interval without a limit. [Guided example](getting-started.md#record-a-guided-flow) · [Point to several steps](getting-started.md#show-me-on-screen)

Use **Finish and review flow** to inspect your graph. Save it or keep a draft. The **Drafts** card shows a count and a preview. Open it to resume a recording or confirm removal of a draft. Removing a draft leaves any saved version intact.

### Recording data and models

Accessibility can read visible labels, editable fields and control attributes. It also performs configured interactions such as taps, swipes and text entry. The recorder asks before using Accessibility, even when the service is already enabled. It asks separately before sharing with a remote assistant. Cancel keeps the setup open. A model can suggest a match during setup. On replay, Flow Builder follows your saved graph without using a language model to decide what to do next.

An on-device model processes requests locally. Ollama and cloud assistants can receive your instructions, corrections, conditions, step type and recording progress. With Cloud API, your phone matches controls. If it cannot identify one, point to it on screen. On Android 11–13, the recorder checks a temporary display capture locally, and your phone matches controls for every assistant. If the screen is blank or unreadable, recording or replay stops. On Android 14 and newer, the recorder checks the selected window and Ollama may also receive a target and a shortlist of visible labels, roles, positions and identifiers. These can contain personal data. Check the host before continuing. A local network address alone does not guarantee encryption.

Switching the assistant for a recording keeps the current step and approved nodes. Future requests can include relevant step context. The switch does not change your default assistant. If Ollama is offline, retry or choose another assistant explicitly.

Flow Builder processes image matching locally. Drafts and flows can retain text, labels, image crops and optional screenshots. Check exported files and backups before sharing them. [Privacy policy](../PRIVACY_POLICY.md)

## System Context

Each saved automation, called a *slot* in the code, pairs a trigger with one or more actions. You can enable or pause it from its list.

| Trigger | What you configure |
| --- | --- |
| Location-Based | Set coordinates, radius, active days, a time window and an optional reminder. Type coordinates, request your position or choose a place on the optional web map. |
| Time of Day | A local clock time, once or daily. Android can deliver the alarm later when exact alarm access is unavailable. |
| Battery Level | A percentage at or above, or at or below, a threshold. It can fire again after the level leaves the range and returns. |
| Wi-Fi Connectivity | Choose connect or disconnect. Leave the network name blank for any Wi-Fi. To match a specific network, enter its exact name and allow location access. A disconnect uses the name identified while connected. If Android hides the name, the specific rule skips that event. |
| App Specific | A selected app entering or leaving the foreground. “Close” here means switching away from the app. |

**Pick from Map** opens a fresh map in your browser. Autonion keeps your existing coordinates and radius out of the link. The site loads OpenStreetMap tiles and asks the browser for your current position. You can decline and move the pin yourself. Confirm a selection to bring the new coordinates and radius back into the form. The optional **Search Address** feature sends the address to Google Gemini, independently of your chosen assistant.

Location slots check both geofence presence and the active time window. A slot can fire while you are already inside when the window starts. Autonion asks Google Play services to monitor these boundaries and restores registrations after a reboot, a clock or time-zone change, or an app update. If a saved trigger is inactive, check Location and Google Location Accuracy, then choose **Retry**. Use **Stop all** in Location Automations or the status notification to pause all location rules without deleting them. The in-app control also works when notifications are off.

The action picker supports ten action types. You can send an SMS, change ring/media/alarm volume and ringer mode, set brightness, toggle Do Not Disturb, toggle auto-rotate, set screen timeout, keep the screen awake, launch an app or open its info page, show a notification (including a delayed reminder), and request Battery Saver. Android can deny the Battery Saver setting on ordinary devices. [Feature permissions](getting-started.md#permissions-by-feature)

**Volume changes** are checked against the levels Android reports. Android may block some changes in the background. Check Automation Debugger for the requested and observed levels. If a warning offers **Review levels**, open it within five minutes and select **Apply now** to retry the listed settings. This leaves the other actions in the rule alone.

## Omni-Chat

Open the floating Omni-Chat button on **Home**. The **FAQ** tab works offline. Chat offers contextual suggestions, guided walkthroughs and locally saved history. Choose an AI provider in Omni-Chat settings or from **Assistant settings** in the recorder.

The on-device intent classifier uses command patterns, MiniLM embeddings and checks for actionable language. It routes a request to direct actions, a repeating timer, the assisted recorder, a paired desktop, or help. For questions in Chat, the selected assistant receives a matching FAQ or relevant passages from the bundled guides. **On-device AI**, **Local Ollama** and **Cloud AI** identify generated replies. **FAQ** and **Knowledge** identify saved help when a model is unavailable, returns no answer or fails a safety check. The `/android` and `/desktop` prefixes select a device explicitly.

Expanding a question in **FAQ** reads the saved answer locally. Choose **Ask my assistant in chat** to send it to your selected model. Cloud replies from a recognized preset include an external provider link. Opening it sends no chat text or API key. Local models and custom endpoints have no provider link.

For requests that open the recorder, follow [Record with assistance](#record-with-assistance). Direct commands and timer actions have their own behavior. Check the destination before making a request. When a model answers a chat question, the selected provider may receive recent messages and relevant help excerpts.

| Inference mode | Where it runs |
| --- | --- |
| On-Device SLM | A compatible model imported onto the phone. GGUF uses llama.cpp. Legacy MediaPipe `.bin` and `.task` models are also supported. |
| Server LLM | Enable **Share local AI models** in the paired Agent’s Connect tab or enter a custom HTTPS Ollama server. Turning sharing off or revoking the pairing stops access through the Agent. |
| Cloud API | The selected provider receives the prompt and relevant context. Presets cover OpenAI, Google Gemini, Groq, DeepSeek, Mistral AI, Together AI, OpenRouter and Ollama Cloud. A custom OpenAI-compatible endpoint is also available. |

Assisted recording uses visible Android controls and images, including in browsers. The [Android browser extension](https://github.com/Autonion/Autonion-Android-Extension) is a separate integration. [AI setup](getting-started.md#connect-an-ai-engine)

## Cross-Device Sync

For Autonion 1.2.0, install Windows Agent 2.1.0. On Android 17, use **Choose desktop**. On earlier versions, select a discovered PC. Compare the codes on both screens before entering the six-digit PIN on Android. Pair again after upgrading a legacy connection. Connect once while signed in after updating the Windows helper. [Pairing and reconnecting](getting-started.md#pair-a-windows-pc)

| Tab or control | What it does |
| --- | --- |
| Devices | Select a PC and manage pairing. **Sync clipboard** starts off. If enabled, text can travel both ways and Android can send supported clipboard images to Windows. Turn it off before copying sensitive content. |
| Rules | With the full Agent connected, define event/action rules. The Android rule list is held in memory for the current app process. |
| Flows | Start or stop saved desktop flows and follow step updates. When Devices shows **Unlock service · Encrypted**, only previously configured unlock flows are available. |
| Ask | Send a desktop command and follow its replies. Supported results offer **Save as Flow** on the PC. |
| Hardware Remote | Map single taps, double taps and long presses of Volume Up or Down to desktop keys, such as the arrow keys for advancing slides. Requires Accessibility and an unlocked Desktop Agent. For screen-off single taps, enable Screen-off controls before Start Remote. This uses silent audio until Stop or disconnect. Other media volume changes can trigger a mapped key. If the connection drops while the phone is locked, check the app’s battery settings. On [Realme](https://www.realme.com/ph/support/kw/doc/2068409), allowing background activity may help and can increase battery use. Reconnect and select Start Remote after a disconnect. |

Desktop flows are authored in the Windows Agent. Browser tasks on the PC can use its Chrome/Edge extension. [Desktop Agent](https://github.com/Autonion/Autonion-Agent) · [Desktop browser extension](https://github.com/Autonion/Autonion-Extension) · [Bundled desktop guide](../app/src/main/assets/knowledge/desktop_agent_guide.md)

## Debugger, backup and settings

- **Video tutorials** is under **Settings → Help & feedback**. Choose a feature to open its video on YouTube. **Earlier version** groups demos that show older controls. The list also includes the overview from **What’s new** when one is available. Feature tips and help menus still open the same videos.
- **Debugger** groups runtime logs by feature. Filter by level and expand an entry to see its time, source, message and any recorded metadata.
- **Backup & Restore** exports selected gesture, vision and screen-recognition presets, flows, images, excluded apps, and the database containing system presets, chat history and logs. Referenced images travel with selected presets and flows. You can encrypt the archive with a password. Restore merges data and reports skipped items or missing captures. On a new phone, set up models, credentials, pairings and Android permissions separately.
- **Excluded Apps** pauses accessibility automation for selected apps. **Strict Security Mode** disables the service when an excluded app opens and requires re-enabling it in Android Settings. **Banking Mode** lets you disable the automation service component yourself.
- First-launch onboarding, feature tips, **What’s New** and guided walkthroughs help you find the controls. Home adapts to phone and tablet widths. The app also integrates Google Play in-app updates.
- **Age & Compliance** shows which age sharing rules Google Play applies. When sharing is optional, choose **Check sharing with Google Play** to start. If Google Play requests verification, open the Play Store, complete its steps and return. **Check again** refreshes the result. A parent declining a significant app change restricts the main screen. Declining optional age sharing leaves it available.

[Android app guide](../app/src/main/assets/knowledge/android_app_guide.md) · [Privacy policy](../PRIVACY_POLICY.md) · [Project overview](PROJECT_OVERVIEW.md)
