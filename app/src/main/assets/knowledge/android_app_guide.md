# Autonion Android App Guide

## Overview

Autonion lets you create Android workflows, replay gestures, set up system triggers and connect a desktop. Semantic Automation has moved into Flow Builder. You can build and run flows manually on Android 7.0 and newer. On Android 11 and newer, tap Trace in the editor toolbar for Record with assistance.

## Feature Summary

- Omni-Chat answers questions, opens tools and handles supported commands.
- Flow Builder connects steps on a canvas. Record with assistance lets you describe a task or point to a control. You approve steps and choose when to run the flow.
- Cross-Device Sync pairs a desktop to send commands, start desktop flows and optionally sync text both ways or send clipboard images to Windows.
- Gesture Recording saves taps, long presses and swipes at positions you set.
- System Context runs configured actions on time, location, battery, Wi-Fi or app events.
- Visual Triggers matches images against regions you choose.
- UI Recognition AI works with screen elements and text. In Flow Builder, look for the Screen Understanding node.

## Core Architecture

Autonion uses a layered architecture:
- NLU (Natural Language Understanding) layer classifies every user input into an intent type
- Each intent routes to direct actions, assisted recording, the desktop, FAQ or knowledge search.
- Android Accessibility can inspect visible app controls, read selected text, and perform gestures or text entry for configured actions.
- An optional Python Bridge on desktop handles system-level desktop actions
- A browser extension bridge enables web page DOM interaction for browser automation

## Features

### Video tutorials

Open Settings → Help & feedback → Video tutorials. Select a feature to watch its demo on YouTube. The same links appear in feature tips or help menus. You can browse the list offline without an AI model or a paired PC. Watching a video requires internet access.

Earlier version groups videos that show an older layout. If a tutorial mentions Semantic Automation, open Flow Builder and tap Trace in the editor toolbar for Record with assistance on Android 11 or later. If a new release video is unavailable, the Autonion overview may cover an earlier version. Read Settings → What’s new for the current release notes.

### Omni-Chat (Unified Chatbot Interface)
The Omni-Chat is the main interaction point. It is accessible via the floating action button (FAB) on any screen in the app.

How Omni-Chat works:
1. Tap the glowing FAB button (bottom-right of any screen) to open the chat.
2. Type a command or question in the input field.
3. The on-device NLU Intent Classifier automatically routes your input to the right engine.
4. You see real-time status updates with mode indicator badges showing which engine handled the request.

Omni-Chat modes and what they mean:
- Direct (target icon): Instant key presses or text input, no AI needed. Example: "press enter", "type hello".
- A supported Android device task can open Flow Builder with your request. Review the proposed app and actions there. Direct input commands and timers have separate behavior.
- Desktop (link icon): Command sent to connected desktop computer. Example: "on my laptop open chrome".
- Timer (clock icon): Scheduled or recurring task with stop control. Example: "click next every 1 minute".
- On-device AI, Local Ollama and Cloud AI identify the model type that generated an answer using Autonion help. Exact FAQ questions in Chat also use the chosen model.
- FAQ and Knowledge indicate saved help. If the assistant is unavailable, returns an empty answer or the response fails a safety check, Chat can show a saved excerpt.
- A support link under a recognized cloud provider's answer opens the provider's site. No chat text or API key is attached. Local models and custom endpoints have no provider link.
- System (gear icon): Error or system notification messages.

Forcing a specific device:
- Type /android followed by your command to force execution on the Android device.
- Type /desktop followed by your command to force execution on the desktop.
- Without a prefix, the NLU classifier decides automatically.

Contextual FAQ chips:
- When you open Omni-Chat, suggested question chips appear at the top based on which screen you are on.
- On Home you see general tips. On Cross-Device you see connection tips. In Flow Builder you see workflow tips.

FAQ Browser:
- Open the FAQ tab. Search or expand a saved answer offline.
- Choose Ask my assistant in chat to ask your selected model. Remote assistants can receive the question, relevant reference text and recent chat history.

LLM settings inside Omni-Chat:
- Tap the gear icon in the chat header to open in-chat settings.
- Choose a paired Agent sharing local models, or enter the HTTPS base URL of your own Ollama server.
- You can switch between available models.
- Choose On-Device SLM for local inference, Server LLM for a paired Agent or HTTPS Ollama server, or Cloud API for a provider you configure. You can read the FAQ without a connection.
- The connection auto-reconnects when the chat is reopened.

### Record with assistance

Open Home → Flow Builder to create or edit a flow. Manual editing and playback work on Android 7.0 and newer. Semantic Automation has moved into Flow Builder as Record with assistance. Recording and replaying assisted steps require Android 11 or newer. Tap Trace in the editor toolbar to start.

#### Describe a task

Choose a model and enter a specific request such as “Open YouTube and go to Shorts”. Tap Ask assistant. Review the app and proposed steps. If the assistant needs more information, answer the question or edit the request. Approving the launch opens the app. In a new flow this sets the Start app. In an existing flow, check which endpoint you are extending.

Accessibility reads visible control labels, roles and identifiers. Check the highlight before interacting. Retry search rescans the current screen without saving a step. Use the manual picker if the match is wrong. When the panel explicitly offers the shortcut, tapping the highlight saves the step and immediately taps the app. Save and tap or Save, tap and continue also performs the action. Use Save only when available to record without trying it. Undo changes the graph. It cannot reverse an action that already occurred in another app.

For a message step, check the recipient, text and any repeat settings. Entering text can change the live draft. Saving a Send step can cause a real message to be sent on replay. Use a test conversation and get permission before sending anything to another person.

#### Show me on screen

You can start without a prompt or a model. Choose Show me on screen and navigate to the app yourself. Tap Trace → Point on screen, then touch the target. The point picker selects without tapping the app. Choose Tap once or describe the action in the reply field. The recorder only adds steps you approve.

Use Screen Understanding for a control with a stable label or ID. For an icon or picture, use Image Match to select a crop. For text entry, choose an editable field. Avoid private content and respect protected screens.

If visible words aren’t detected as controls, choose **Text (OCR)** in Trace’s match options or reply “use OCR”. Approve Android screen sharing, tap one unique line in the capture and save the target. Trace reads the text on your device. Replay looks for the same line in the selected app each time, even if it moved. Duplicate matches stop the tap. Use Image Match if several labels are identical. OCR cannot read protected screens or select an unrelated app’s overlay.

In a new flow, choose Review start and decide how to reach this screen on replay. You can prepare the screen yourself, open the app from Start, or teach the navigation steps. Save the step. Navigate to another screen if needed, then tap Add next step or describe the next action. Add condition and Finish and review flow are separate choices. Pointing to a second target does not require opening More.

#### Conditions, watches and retries

For an eligible target, choose Add condition. Enter “If the image is missing, swipe down every 3 seconds” and choose Review condition. The interval controls timing. Enter a retry count or select Until found or stopped. Verify the recovery direction and the connections in Flow Builder. A match can continue to the next step. A one-time delay only waits.

“Tap it whenever it appears” creates an appearance watch. The target must disappear before another appearance counts. A watch that runs until stopped has no normal next step. Choose Set a limit and add a step and enter the intended tap count to continue afterward. Use Stop to end a running loop.

#### Drafts and replay

Finish and review flow returns to the canvas. Check the targets, text and branches. Choose Save to keep a flow or Keep draft when leaving an unfinished recording. In Flow Builder, tap Drafts to see the newest recordings first. Check the app, node count and time. Tap a row to resume or confirm Discard to remove only the draft. A saved version stays intact.

Run executes the configured graph on the phone without asking a language model for further actions. Other apps in the flow may use a network. A protected screen, missing permission or ambiguous target can interrupt a run. Stop the run and inspect the node before trying again.

#### Assistant choice and privacy

The model picker changes the assistant for this recording. Switch assistant keeps the approved nodes and current step. It does not move a full chat transcript between models. Review what the next endpoint can receive. If Ollama is offline, retry or choose another assistant. The offline FAQ and manual recording remain available.

On-device inference stays on your phone. Cloud API requests can include your description, answers, conditions, step type and recording progress. With Cloud API, the phone matches visible controls. If it cannot identify a control, point to it on screen. On Android 11–13, the recorder checks a temporary display capture locally and matches controls on your phone for every assistant. On Android 14 and newer, an Ollama server may also receive target names and candidate labels, roles, positions and IDs. These can reveal personal information. The recorder matches images locally. Drafts and flows can retain text, target details, crops and optional screenshots. Review exports and backups before sharing. Avoid credentials, private messages and payment data.

### NLU Intent Classifier (How Commands Are Routed)
The Intent Classifier is the brain that decides what to do with every user message. It runs entirely on-device with no network calls.

Classification tiers:
1. Fast Heuristic Check (about 1ms): Uses regex patterns to detect obvious commands like key presses ("press enter"), toggles ("turn on wifi"), schedules ("click next every 1 minute"), cross-device commands ("on my laptop open chrome"), and questions ("how do I...").
2. Semantic Embedding Match (about 10ms): If heuristics don't match, the classifier uses MiniLM sentence embeddings to compare the user input against canonical example phrases for each intent type. The intent with the highest cosine similarity above 0.55 threshold wins.
3. Validation Gate: For DEVICE_AUTOMATION and DIRECT_TOGGLE intents, a validation gate checks whether the prompt has actionable content (a target app, a toggle target, or a task verb in command form). If the prompt is phrased as a question rather than a command, it reclassifies to Q_AND_A. This prevents questions like "how does bluetooth work" from triggering system toggles.

Intent types:
- DIRECT_KEY_ACTION: Press a specific key or type text. Examples: "press enter", "type hello world"
- DIRECT_TOGGLE: Open the guided recorder with the original toggle request.
- SCHEDULED_ACTION: Repeat an action on a timer. Examples: "click next every 1 minute", "press space 5 times"
- DEVICE_AUTOMATION: Open the guided recorder with a task such as "open YouTube and go to Shorts".
- CROSS_DEVICE: Command targeted at the desktop computer. Examples: "on my laptop open chrome", "on desktop open notepad"
- FAQ: Question that matches the FAQ database. Detected via semantic similarity.
- Q_AND_A: General knowledge question answered via RAG or LLM. Examples: "what features does this app have?", "how to set up Ollama?"

### Cross-Device Automation
Send commands from your Android device to your desktop computer and receive real-time responses. Cross-device automation requires a separate companion app called the Autonion Desktop Agent (also known as Autonion-Agent) to be installed and running on the target computer. You must download and install the Autonion Desktop Agent from github.com/Autonion/Autonion-Agent/releases. Without the Desktop Agent running on the target computer, cross-device automation will not work.

Important: For browser-based cross-device tasks (such as web searches, opening websites, or interacting with web pages), the Autonion Extension is also essential. The Desktop Agent alone handles system-level actions (key presses, app launching, file operations), but web page DOM interaction requires the Autonion Extension installed in Chrome or Edge on the desktop. Without it, the system can only use the less-reliable Windows accessibility tree for web content. See the "Browser Automation" section below for installation steps.

How cross-device communication works:
1. The Agent advertises _myautomation._tcp on your local network. On Android 17 or later, tap Choose desktop. On earlier versions, select the PC from the discovered devices.
2. Update Autonion Agent to 2.1.0 or later. Use the same trusted Wi-Fi network and allow new pairings in Connect on the PC. On Android open Cross-Device Sync → Devices and select the PC. Compare the security code on both screens. Cancel if they differ. When they match, confirm and enter the six-digit PIN before it expires. Older pairings need this once to establish the encrypted connection.
3. After confirmation, the phone remembers the certificate and reconnects to that Agent. Compare the codes again if you need to pair after an identity change.
4. Signed-in Agent connections use WSS on the advertised port, usually TCP 4546. Only the signed-in Agent can share Ollama.
5. Command routing: When you send a command, the Android NLU classifies the intent. If it detects cross-device keywords ("on my laptop", "on desktop", "on my pc"), the command is sent to the Desktop Agent via WebSocket.
6. Two-way feedback: The Desktop Agent sends status updates back to Android in real-time: started, in_progress (with step descriptions), completed, failed, scheduled, or cancelled. These appear as messages in Omni-Chat.
7. Transaction tracking: Every command gets a unique transaction ID. This ensures status updates are matched to the right command and duplicate responses are filtered out.

Cross-device screen tabs:
The Cross-Device Automation screen on Android has four tabs:
- Devices tab: Discover, pair, and manage connected desktop devices. Shows connection status and allows OTP pairing.
- Rules tab: Create and manage automation trigger rules that execute on the Desktop when conditions are met. Requires a full agent connection.
- Flows tab: Browse and remotely trigger Desktop Flows created on the Autonion Desktop Agent. See the "Desktop Flows" section below.
- Ask tab: Send natural language commands to the desktop and receive real-time responses.

Cross-device features:
- Natural language commands sent to the desktop and executed by the Desktop Agent
- Secure OTP-based device pairing with 6-digit PIN verification
- Paired device management: View paired devices, revoke pairings, toggle "Allow New Pairings" on/off from the Desktop Agent
- Remote Desktop Flow triggering from the Flows tab (list, trigger, stop, real-time progress)
- Desktop unlock from phone — unlock your Windows PC remotely, even before login (pre-login service mode)
- Turn on Sync clipboard under Devices to share copied text in both directions. Android can also send supported clipboard images to Windows. You may need to enable Accessibility. Turn sync off before copying private content.
- Rule-based automation triggers. You can register trigger rules from Android that execute on the Desktop when conditions are met.
- Scheduled/recurring actions. Example: "press next every 30 seconds on desktop" starts a timer on the Desktop that executes the key press repeatedly.
- Structured commands. For simple key presses, the command is sent with structured data (key name, key code) so the Desktop can execute it directly without LLM involvement. This is faster and more reliable.\r
- Hardware Remote. Map your phone's physical volume buttons to send keyboard commands to the desktop (e.g., Volume Up → Next slide, Volume Down → Previous slide). Supports single tap, double tap, and long press gestures — each can be mapped to different desktop key actions (Enter, Space, Arrow keys, Escape, Backspace). Enable Autonion Accessibility and connect to an unlocked Desktop Agent first. For screen-off use, assign a single tap and leave Screen-off controls enabled. Selecting Start Remote starts a silent audio stream for that session. Other media volume changes may trigger mapped keys. Turn off Screen-off controls before starting if you prefer to use the remote without audio. Stop the session in the app or from the notification. Disconnecting ends the session. Reconnecting requires another Start Remote. If the desktop disconnects while the phone is locked, check Autonion’s app battery settings. On Realme, open App info → Battery usage → Allow background activity. This may increase battery use. Ideal for presentations, media control, or hands-free desktop navigation. Open Cross-Device Sync → Devices → Hardware Remote or use the remote icon in the top bar.

Setup steps:
1. Download and install the Autonion Desktop Agent from github.com/Autonion/Autonion-Agent/releases on your Windows PC (Flutter-based app, also called Autonion-Agent).
2. For browser tasks on the desktop: also install the Autonion Extension from github.com/Autonion/Autonion-Extension/releases. Download the ZIP, extract it, open Chrome, go to chrome://extensions, enable Developer mode, and click "Load unpacked" to load the extracted folder. Without the Autonion Extension, web automation on the desktop falls back to the less-reliable Windows accessibility tree.
3. Run the Desktop Agent on your PC. Make sure both your Android device and PC are on the same WiFi network.
4. Open Cross-Device Automation in the Android app.
5. In Devices, tap **Choose desktop** if shown and select your Agent in Android’s picker. Otherwise, wait a few seconds for automatic discovery.
6. Tap the device name. A 6-digit PIN will appear on the Desktop Agent screen.
7. Confirm the security codes match, then enter the PIN on Android. The device should show Encrypted.
8. If discovery fails, check Wi-Fi isolation and the PC's private network firewall settings. For a paired desktop, you can also try **Reconnect by IP address**.

Managing paired devices:
- On the Desktop Agent, go to the Connect tab to see all paired companion devices.
- Toggle "Allow New Pairings" on/off to control whether new devices can pair.
- Revoke a device's pairing to disconnect it permanently.
- Paired devices reconnect automatically when both are on the same network.

#### Desktop Flows (Remote Flow Triggering)
The Flows tab in the Cross-Device screen lets you browse and control automation flows created on the Desktop Agent.

How it works:
1. The Android app requests the list of saved desktop flows via WebSocket.
2. Each flow shows its name, description, node count, and trigger type.
3. Tap a flow card to trigger it on the Desktop Agent remotely.
4. Real-time progress updates show step-by-step execution: which node is running, current step, total steps.
5. You can stop a running flow at any time.

For remote Windows unlock, connect Autonion 1.2.0 to Agent 2.1.0 once while signed in after updating. This lets the phone verify the Windows helper. When Devices shows Unlock service · Encrypted, Flows lists configured unlock flows. For all other desktop features, reconnect to the full Agent after signing in.

### Gesture Recording and Playback
Record touch interactions on your screen and replay them automatically.

How it works:
1. Open Gesture Recording from the home screen.
2. Tap "Record" to start. A transparent overlay appears on your screen.
3. Perform your touch gestures: taps, swipes, long presses, drags.
4. Tap the overlay stop button when done.
5. Name your recording and save it.
6. To replay, select the saved recording and tap "Play".
7. The recorded gestures are replayed at the same coordinates and timing.

Important notes:
- Requires the Accessibility Service to be enabled
- Gestures are coordinate-based, meaning they will tap at the exact X,Y pixel positions. This works best if the screen layout has not changed since recording.
- Does not support screen rotation changes during replay
- Great for repetitive tasks like farming in games, filling out forms, or clicking through sequences

### Flow Builder
Create visual automation workflows using a drag-and-drop interface. Available on both Android (Automation Companion app) and Desktop (Autonion Desktop Agent).

#### Android Flow Builder
Node types available on Android:
- Start: Entry point for every flow
- Gesture: Tap, long press, swipe, or custom gesture at specific coordinates or from context
- Screen Understanding: AI-powered screen analysis with three modes (see below)
- Visual Trigger: Image template matching to detect and act on visual patterns
- Delay: Wait for a specified duration before continuing
- Launch App: Open a specific application
- Repeat: Run the connected nodes a set number of times or choose Repeat Forever
- Clipboard: Read or write clipboard content
- Input: Type text from a static string or dynamic context variable

Screen Understanding node (formerly "Screen ML") has three modes:
- Elements mode (YOLO + UI Attributes): Uses YOLO object detection combined with accessibility tree augmentation. Best for complex UIs where visual detection and accessibility data complement each other. Can identify buttons, text fields, icons, and other UI components.
- UI Attribute mode (Accessibility-only): Uses only the Android accessibility tree to find and interact with elements. No screenshot or ML model required. Lightweight and fast, works well for apps with good accessibility support.
- OCR mode (Text Recognition): Uses ML Kit text recognition to read text on screen. Can search for specific text, extract all visible text, and interact with elements identified by their text content.

Other components:
- Edge conditions: Conditional branching between nodes based on context variable values
- Connections: Visual links between nodes that define the execution order

How to create a flow on Android:
1. Open Flow Builder from the home screen.
2. Tap "+" to create a new flow.
3. Configure the existing Start node. Choose an app if you want the flow to open it.
4. Add action nodes from the palette (gesture, screen understanding, delay, etc.).
5. Connect nodes by dragging between their connection points.
6. Configure each node (e.g., set tap coordinates, choose Screen Understanding mode, enter text).
7. Tap "Save" to save the flow.
8. Tap "Run" to execute immediately.

**Example — scroll until an image appears**

1. Connect Start → Repeat → Image Match and choose **Repeat Forever**. Set **Delay Between Iterations** to give the screen time to settle after each scroll.
2. Connect Image Match to a swipe Gesture. Set that edge to **If Image Not Found** and use the Image Match output key (normally `match_result`). Connect Gesture back to Image Match, or leave Gesture as the last node in the pass.
3. Add a second edge from Image Match to a different node and set it to **Stop Execution**. When the image appears, the swipe condition is false and the stop edge finishes the flow before its destination runs. To perform an action on a match first, use **If Image Found** to reach that action and put the stop edge on its output.

A Repeat pass ends when its path ends or an edge leads back to a node already visited in that pass, including Repeat itself. If another pass is due, the delay runs once and execution starts again at the first connected node. A fixed count finishes the flow after the last pass. You can also stop the flow manually.

If an image check has a **Retry on Failure** edge, it retries a miss before choosing a branch. After retries, a miss takes **If Image Not Found** for the same output key, then the failure port if present, then **Else** or **Stop Execution**. With no such edge, the path ends. Capture and configuration errors use retries and the failure port.

#### Desktop Flow Builder (Autonion Desktop Agent)
The Autonion Desktop Agent has its own Flows tab with a full visual node-based workflow editor. Desktop flows support 18+ node types:
- Start, Click, Double Click, Right Click, Type Text, Keyboard (hotkey combos like Ctrl+S, Alt+Tab)
- Launch App, Delay, Screenshot, Scroll, Swipe
- Repeat, Conditional (if/else branching based on UI state)
- Visual Trigger (image template matching on desktop screen)
- UI Detect (Windows UIA attribute matching by automation ID, class name, role)
- Unlock (remotely unlock the Windows desktop)
- Data Iterator (iterate through lists/grids/tables using the accessibility tree)
- Done (marks flow completion)

Desktop flow triggers:
- Manual: User clicks "Run" in the UI
- Hotkey: A global OS hotkey fires the flow (e.g., Ctrl+Shift+F1)
- Element Appears: A UIA element matching specific attributes appears on screen
- Scheduled: Timed/recurring execution at set intervals

Desktop flows can be triggered remotely from the Android app's Cross-Device > Flows tab.

Tip: Enable the Accessibility Service before running flows that interact with UI elements.

### System Context Automation

**Volume changes** are checked against the levels Android reports. Android may block some changes in the background. Check Automation Debugger for the requested and observed levels. If a warning offers **Review levels**, open it within five minutes and select **Apply now** to retry the listed settings. This leaves the other actions in the rule alone.

Automations that respond to system-level context changes. This feature allows you to set automations based on battery percentage, location, time, WiFi connectivity, and specific apps. If you want to automate something based on battery percentage, location, time of day, WiFi, or a specific app, System Context Automation is the feature to use.

Supported contexts and triggers:
- Battery level triggers: Run automations when battery reaches a certain percentage level. For example, enable power saving mode when battery drops to 20%, or send a notification when battery reaches 100%. You can set any battery percentage as a trigger threshold. This is how you automate actions based on battery percentage.
- Location-based triggers use Google Play services geofences. A rule can run when you enter the saved radius during its time window or when the window begins while you are inside. Leaving clears your presence. Precise and background location enable detection while the app is closed. Check Location and Google Location Accuracy if a trigger is inactive. Use Stop all in Location Automations or the monitoring notification to pause rules without deleting them.
- Pick from Map opens an online map without sending the coordinates or radius in the form. It uses OpenStreetMap tiles and separately asks your browser for your position. You can decline, move the marker, set the radius and confirm to return the selection to Autonion. Only submitting Search Address sends the typed address to Google Gemini. You can also enter coordinates directly in Autonion.
- Time of Day schedules a one-time or daily action, such as turning on Do Not Disturb at 10 PM.
- Wi-Fi rules respond to a connection or disconnection. Leave the network name blank for any network. To match a specific name, enable Location and grant precise and background location access.
- Apps rules respond when an app enters or leaves the foreground. For example, enable Do Not Disturb when you open a game. Switching to another app counts as leaving.

### Visual Trigger Automation
Screen-pattern-based automations that watch for specific visual elements on screen. This is the feature for triggering automation based on images. Visual Triggers use image template matching to detect when a specific image pattern appears on screen and then automatically execute a configured action.

How it works:
1. Capture a screen region as a trigger pattern (take a screenshot and crop the area of interest).
2. The system continuously monitors the screen using template matching (image comparison).
3. When the matching pattern is detected on screen, the configured action executes automatically.
4. The matching is image-based, meaning it compares pixel patterns to find visual elements.

Use cases:
- Detecting notification badges on app icons and auto-opening the app
- Waiting for a specific loading screen to finish before proceeding
- Auto-clicking when a specific button or dialog appears on screen
- Monitoring for visual changes like new messages, alerts, or status changes
- Game automation: detecting specific game states or UI elements and responding

Important notes:
- Requires the Accessibility Service to be enabled for action execution
- The trigger pattern must be a clear, distinctive image region for reliable matching
- Works with any app or screen on the device
- Can be combined with other automations like Flow Builder for complex workflows

### Screen Understanding AI (formerly UI Recognition / Screen ML)
AI-powered screen understanding using machine learning models. This feature has three operating modes that can be selected in both the Flow Builder and the standalone Screen Understanding interface.

Three operating modes:
1. Elements mode (YOLO + UI Attributes): Combines YOLO (You Only Look Once) object detection with accessibility tree augmentation. The YOLO model detects UI elements visually (buttons, text fields, images, icons) and the accessibility tree provides additional text, labels, and roles. This hybrid approach gives the most complete picture of the screen. Best for complex UIs or apps with incomplete accessibility support.
2. UI Attribute mode (Accessibility-only): Uses only the Android accessibility tree to discover interactive elements. No screenshot or ML model is needed. Lightweight and fast. Works well for standard Android apps with proper accessibility labels. Does not require screen capture permission.
3. OCR mode (Text Recognition): Uses ML Kit text recognition to read and locate text on screen. Can search for specific text strings, extract all visible text, and identify text position for interaction. Useful for interacting with custom-drawn text, game UIs, or elements that lack accessibility labels.

Key capabilities across all modes:
- Dynamic UI handling: Handles UI changes in real-time. Unlike coordinate-based approaches (gesture recording), Screen Understanding adapts to layout changes because it re-detects elements each time rather than relying on fixed positions.
- Multi-strategy element matching: When replaying automation steps, the engine uses a cascade of matching strategies: (1) Text + label exact match, (2) Label + IoU spatial match, (3) Label + closest distance fallback. This makes automations resilient to minor layout changes.
- Resolution-independent matching: Normalizes coordinates so automations recorded on one device can replay on different screen sizes.
- Accessibility tree fallback: OCR mode falls back to the accessibility tree if ML Kit cannot find the target text, ensuring reliability.

How Screen Understanding helps with automation:
- Can automate clicks on elements identified by OCR text recognition
- Provides visual element detection as a fallback when the accessibility tree does not expose certain elements
- Handles dynamic and changing UIs because it re-detects elements each time rather than using stored coordinates
- Works across all apps including those with custom or non-standard UI frameworks

Use cases:
- Automating clicks on text identified by OCR (e.g., click on a specific label or price)
- Detecting and interacting with UI elements in apps that have poor accessibility support
- Handling dynamic UIs that change layout frequently
- Adding a visual check to a recorded flow
- Creating reliable automation steps in Flow Builder that work across app updates

### Browser Automation (Extension Bridge)
Assisted recording in an Android browser works through visible controls and screen images. Open the browser as the Start app and approve each step. If a page does not expose a recognizable control, select an image or configure Screen Understanding.

The Android extension bridge accepts page snapshots from supported browsers on the same device over a loopback WebSocket on port 54321. The desktop extension connects to the Windows Desktop Agent.

#### Installing the Autonion Extension (Desktop Chrome/Edge)
The Autonion Extension is a Chrome extension for desktop browsers that enables cross-device browser automation. When installed on your desktop Chrome or Edge browser, it allows the Autonion Desktop Agent to interact with web page content directly through the DOM instead of using the less-reliable Windows accessibility tree.

Step-by-step installation:
1. Go to github.com/Autonion/Autonion-Extension/releases and download the latest ZIP file.
2. Extract the downloaded ZIP file to a folder on your computer (e.g., Desktop or Documents).
3. Open Google Chrome (or Microsoft Edge).
4. Navigate to chrome://extensions in the address bar (or edge://extensions for Edge).
5. Enable "Developer mode" by toggling the switch in the top-right corner of the extensions page.
6. Click the "Load unpacked" button that appears after enabling Developer mode.
7. In the file dialog, navigate to and select the extracted folder (the one containing manifest.json).
8. The Autonion extension icon will appear in your browser toolbar. Click it to see connection status.
9. The extension automatically connects to the Autonion Desktop Agent when both are running.

Source code: github.com/Autonion/Autonion-Extension

#### Installing the Autonion Android Extension (Mobile Browsers)
The Autonion Android Extension (also called Autonion Semantic Bridge) is the mobile counterpart that runs inside Android browsers supporting extensions. It captures webpage DOM snapshots and relays them to the Autonion Android app via a local WebSocket connection on port 54321. Assisted recording in Flow Builder uses Android controls and screen images.

Step-by-step installation using Lemur Browser (example):
1. Go to github.com/Autonion/Autonion-Android-Extension/releases and download the latest ZIP file to your phone.
2. Extract the ZIP file using a file manager app (e.g., Files by Google, ZArchiver, or any file manager with ZIP support).
3. Open Lemur Browser on your phone.
4. Tap the three-dot menu (⋮) in the top-right corner.
5. Go to "Extensions" from the menu.
6. Enable "Developer mode" if prompted.
7. Tap "Load unpacked" or "Load from folder".
8. Navigate to the extracted folder and select it.
9. The Autonion Semantic Bridge extension will load and automatically connect to the Android app.

Step-by-step installation using Kiwi Browser:
1. Download the ZIP from github.com/Autonion/Autonion-Android-Extension/releases.
2. Extract the ZIP file on your phone.
3. Open Kiwi Browser.
4. Navigate to chrome://extensions in the address bar.
5. Enable "Developer mode" toggle.
6. Tap "Load unpacked" (or "+(from .zip/.crx/.user.js)").
7. Select the extracted extension folder.
8. The extension loads and connects to the Android app automatically.

How to verify the extension is connected:
- Check the browser extension status separately from Flow Builder. Recording visible browser controls does not require the extension.
- The extension popup (tap the extension icon in the browser) shows the connection status to the local WebSocket server.

Source code: github.com/Autonion/Autonion-Android-Extension

#### Difference between the two extensions
- Autonion Extension (Desktop): Runs in Chrome/Edge on your PC. Connects to the Autonion Desktop Agent. Used for cross-device browser automation where you control the desktop browser from your phone.
- Autonion Android Extension (Mobile): Runs in Kiwi/Lemur/Firefox Nightly on your phone. Connects directly to the Autonion Android app. Used for on-device browser automation to help navigate web content in the mobile browser.

### Automation Debugger
Open Debugger and choose Flow Builder to inspect recent execution events. Other categories depend on the feature being used. Older labels such as Semantic Automation can refer to a log category. They do not indicate a separate Home tool. Check logs for private text before sharing.

How to use:
1. Go to Automation Debugger from the home screen.
2. Select a log category tab.
3. View entries with timestamps, severity levels (info, warning, error, success).
4. Tap any entry to see full details.
5. Use this to diagnose why an automation failed or behaved unexpectedly.

For a stopped flow, review the highlighted step in Flow Builder and check the Flow Builder logs for the failure reason.

### Knowledge Base and RAG System
Omni-Chat can answer questions about the app using a built-in knowledge system.

How it works:
1. Knowledge documents (like this guide) are loaded from the app assets at startup.
2. Documents are split into chunks and each chunk is embedded using MiniLM sentence embeddings.
3. When you ask a question, the system finds the most semantically similar knowledge chunks via cosine similarity search (vector search).
4. If an LLM is connected, the chunks are used as context for the LLM to generate a natural language answer.
5. If no LLM is connected, the raw knowledge chunk is shown directly as a fallback.

The FAQ Browser provides instant static answers for 150+ common questions. You can browse FAQs by tapping the book icon in the chat header. FAQ answers are returned instantly without needing an LLM.

## Setup Guide

### Initial Setup
1. Install the app from your preferred source (APK or build from source).
2. Review each permission prompt for the feature you choose. The offline FAQ is available without Accessibility.
3. For recording or replay that needs Accessibility, review the data notice before enabling Autonion in Android Accessibility settings. You can decline or turn it off there later.
4. Approve Android screen sharing only when you need image capture. Stop sharing when you finish.

### Ollama setup

Run Ollama with an installed local model on your PC. Pair the PC in Cross-Device Sync. In Autonion Agent open Connect and turn on Share local AI models. On Android choose Server LLM in Assistant settings or Omni-Chat, select your paired PC and pick a model. Keep Ollama on localhost. In Ollama Settings turn off ‘Expose Ollama to the network’. If you previously changed OLLAMA_HOST, set it to 127.0.0.1:11434 and restart Ollama. You can also enter a trusted HTTPS Ollama base URL without the Agent. Saved HTTP addresses are blocked.

Only enable sharing if you trust every paired phone. Requests can include visible text or help history. The Agent forwards them over loopback to Ollama. Turn off sharing to disconnect all phones from inference, or revoke a phone to remove its pairing.

### Cloud API setup

1. Open the assistant picker in Flow Builder or Omni-Chat settings. Choose Assistant settings if shown, then Cloud API.
2. Read the notice about what goes to the provider. You may decline and use manual recording or an on-device model.
3. Verify the provider, HTTPS endpoint and model. Enter the provider key only in the appropriate settings field. Review charges and data retention with the provider.
4. Check the host shown on Load models before tapping it. Model lookup and connection tests send your API key to that host. Cloud keys are stored in encrypted preferences. If secure storage is unavailable, unlock the phone and try again.
5. Test the connection. If the provider limits requests or times out, retry later or select a different configured assistant. Changing providers can change who receives future requests.

The recorder may send text and descriptions of candidate controls. It processes screen images locally. For chat, the provider may receive recent messages and retrieved help excerpts.

### On-Device SLM Setup (Installing SLM on Mobile)
To run AI models directly on your Android phone without any server, you can install an on-device Small Language Model (SLM). This is called Local SLM mode and it runs entirely on your phone with no network connection needed. The app supports two model formats: GGUF (via llama.cpp) and MediaPipe (.bin/.task).

Step-by-step guide to install an SLM model on your mobile device:
1. Open **Assistant settings** from the recorder and switch to On-Device SLM.
2. Check your device hardware: The AI Engine Hub shows your device's total RAM. Models require a minimum amount of RAM to run. 3B models need at least 4GB RAM. 7B models need at least 8GB RAM.
3. Browse the model catalog: The AI Engine Hub lists available models with their size, RAM requirements, quantization type, and format (GGUF or MediaPipe). Models marked as "Recommended for your device" are the best fit for your hardware.
4. Download the model file: Tap the "Download" button on a compatible model. For GGUF models, this opens HuggingFace where you can download the .gguf file. For MediaPipe models, this opens Kaggle. Download the model file to your phone's storage.
5. Import the model: Go back to the AI Engine Hub in the app. Scroll down to the "Installed Models" section and tap "Import .gguf / .bin". Use the file picker to select the downloaded file. The app validates the file (for GGUF, it checks the magic header) and copies it into its internal storage.
6. Set the model as active: After import, the model appears in the "Installed Models" list with a GGUF or TFLite format badge. Tap on it to set it as the active model. It will show an "ACTIVE" badge.
7. Switch to On-Device SLM mode: In the "Inference Engine" section at the top of the AI Engine Hub, tap "On-Device SLM" to switch from Server LLM or Cloud API to local inference.
8. Start using it: The SLM model is now ready. Ask a question in Omni-Chat. The on-device model will process it locally.

Available GGUF models (recommended):
- Qwen 2.5 3B Instruct (Q4_K_M): Fast and capable. Best balance of speed and quality. About 2GB download from HuggingFace.
- Phi-3.5 Mini Instruct (Q4_K_M): Microsoft's compact model with strong reasoning. About 2.2GB download from HuggingFace.
- Llama 3.2 3B Instruct (Q4_K_M): Meta's latest compact model. Good general-purpose performance. About 2GB download from HuggingFace.
- Gemma 4 / Gemma 3n: Google's latest Gemma models. Available in GGUF format.
- Any compatible GGUF file: The engine supports any GGUF model using a supported architecture (LLaMA, Phi, Qwen, Gemma, etc.).

Available MediaPipe models (legacy):
- Gemma 2B IT (CPU/GPU): Lightweight, fast. Best for devices with 4-6GB RAM. About 1.35GB.
- Gemma 7B IT (CPU/GPU): Smarter reasoning. Needs 8GB+ RAM. About 3.8GB.
- Gemma 2 2B IT: Next-generation Gemma. Better reasoning at 2B size.

Important notes about on-device SLM:
- SLM runs entirely on your phone. No WiFi, no server, no PC needed.
- Response time and accuracy depend on the model, hardware and request. Start with one specific action and check any suggestion before using it.
- The model file stays in app storage. You can delete it from the AI Engine Hub if you need space.
- If your device has less than 4GB RAM, SLM models may cause crashes or extreme slowness.
- If a GGUF model file is corrupted or truncated, the app will detect this and show an error rather than crashing.

### Connecting to Desktop Agent
To use cross-device automation, you must install the Autonion Desktop Agent app on your computer. Download it from github.com/Autonion/Autonion-Agent/releases.

1. Install the Autonion Desktop Agent on your Windows PC (download the installer from github.com/Autonion/Autonion-Agent/releases).
2. Run the Desktop Agent. It will show its WebSocket server port and local IP addresses.
3. Make sure both devices are on the same WiFi network.
4. On the Desktop Agent, go to the Connect tab and make sure "Allow New Pairings" is turned on.
5. Open Cross-Device Automation > Devices. If **Choose desktop** appears, select your Agent in Android’s picker. Otherwise the desktop should appear automatically via mDNS.
6. Tap the device name. A 6-digit PIN will be displayed on the Desktop Agent screen in a pairing dialog.
7. Compare the security codes. Only if they match, confirm and enter the PIN on Android within 120 seconds. If the PIN expires, tap the device again to generate a new one.
8. Once the PIN is verified, the devices are paired and connected. Future connections are automatic.
9. If a paired desktop is offline, choose **Reconnect by IP address** and enter its current private IPv4 address and secure port from the Agent. If Android asks for local network access, you can decline and use **Choose desktop** instead.
10. For browser-based tasks on the desktop, also install the Autonion Extension in Chrome (see the Browser Automation section above).

The Desktop Agent has 7 navigation tabs: Dashboard, Connect, Automate, Flows, AI, Logs, and Settings.

## Troubleshooting

### Automation does random or unexpected things
- During recording, reject an incorrect target. Rescan or select it manually and verify the highlight before accepting.
- During replay, inspect the failed node and its incoming connections. Choose **Select target again** to replace a stale control.
- If an image moved or appeared late, adjust the search area or wait time. Make sure the crop uniquely identifies the target.
- Check which path handles a missing target. An unlimited loop repeats until the target is found or you choose **Stop**.

### Cannot connect to desktop
- Make sure the Autonion Desktop Agent (from github.com/Autonion/Autonion-Agent/releases) is installed and running on your PC.
- Ensure both devices are on the same WiFi network. Mobile data or different networks will not work.
- Check if the Desktop Agent is running and shows a port number and IP address in its window.
- Make sure "Allow New Pairings" is enabled on the Desktop Agent's Connect tab (for first-time pairing).
- First-time pairing requires discovery and a matching security code. If Android has forgotten your selection, use **Choose desktop** again. Direct IP reconnection requires an existing pairing.
- Check Windows Firewall settings. The Desktop Agent needs to accept incoming connections.
- Make sure the secure WebSocket port (default 4546) is not blocked by your router or firewall.
- Try restarting both the Android app and the Desktop Agent.

### PIN pairing issues
- If the PIN does not appear on the Desktop Agent screen, make sure "Allow New Pairings" is turned on in the Connect tab.
- The PIN expires after 120 seconds. If it expires, tap the device again on Android to generate a new PIN.
- If you enter the wrong PIN, an error message appears. Re-enter the correct PIN shown on the Desktop screen.
- Too many failed PIN attempts will temporarily block the pairing request. Wait a moment and try again.
- If a device was previously paired and revoked, you need to pair again with a new PIN.

### LLM server connection fails
Keep the PC signed in, run Ollama and confirm your model is installed with ollama list. Check that Cross-Device Sync shows Encrypted, sharing is enabled in the Agent, and both devices are on the same private network. Select Refresh for the paired PC. For a custom server, check its HTTPS certificate and address. The app does not switch to cloud inference when Ollama is unavailable.

### Accessibility Service keeps disconnecting or stopping
Check that Autonion is still connected under Android Settings → Accessibility. If the connection drops while idle, open the app’s Battery settings and review background activity. Allowing background activity may increase battery use. If Android reports a security warning, leave the protection enabled and check the reported action before continuing.

### Web automation does not work
- You need a compatible browser with the Autonion Android Extension installed. Supported browsers: Kiwi Browser (recommended), Lemur Browser, or Firefox Nightly.
- Download the extension from github.com/Autonion/Autonion-Android-Extension/releases, extract the ZIP, and load it as an unpacked extension in your browser's extension settings.
- Make sure the extension is enabled in the browser's extension settings.
- If the extension cannot connect, check that the ExtensionBridgeServer port (54321) is not being used by another app.
- Confirm that the extension is enabled in the supported browser. For visible controls in a recorded flow, inspect the saved target instead.
- If the engine says "Browser extension not detected", the extension may not be installed or may have lost its connection. Try reopening the browser or reloading the extension.
- Try restarting the browser and reopening the page.
- For desktop browser automation, install the Autonion Extension (desktop version) from github.com/Autonion/Autonion-Extension/releases in Chrome or Edge.

### Omni-Chat answers are not helpful
- Make sure your Ollama server is connected. Without an LLM, answers come from raw knowledge chunks which may not be as clear.
- Try rephrasing your question. The RAG system matches your question against knowledge documents using semantic similarity.
- For specific feature questions, use the FAQ Browser (book icon in chat header) to browse all available questions and answers instantly.
- If you get "I don't have information about that", the topic may not be covered in the knowledge base.

### Scheduled tasks do not run
- Make sure you include time information in your command. Example: "click next every 1 minute" or "press space every 30 seconds".
- For desktop scheduled tasks, both devices must stay connected via WebSocket.
- On Android, scheduled tasks run as coroutines in the app. If the app is killed, the schedule stops. Use the lock-in-recents technique.

### Clipboard sync is not working
- Both devices must be connected via the Cross-Device Automation feature.
- Clipboard sync only works for text content. Images and files are not supported.
- There can be a 1-2 second delay between copying and syncing.
- Check that the Desktop Agent is running and connected.

## Privacy and Security

- Autonion checks a public GitHub Pages file for tutorial links when you open or return to the app, normally at most once every 24 hours. GitHub receives your IP address. This request contains no chat, clipboard, screen or automation content. The app keeps the last valid list on your device. YouTube opens only when you choose to watch a video.
- Accessibility may expose personal text, labels, identifiers, foreground apps and editable fields. Use only the permissions needed for your intended task. You can disable the service in Android Settings.
- The FAQ is bundled locally. When you ask a model to answer a question, the selected endpoint may receive the question, conversation context and help excerpts.
- For recording, check the selected assistant before submitting a prompt, approving a screen search or asking for a correction. Server LLM and Cloud API requests leave your phone.
- Screen images used by the recorder are processed locally. Crops, screenshots, labels and text may persist in drafts, saved flows or exported files. Keep archives private.
- Cross-device commands and optional clipboard sync transfer information to the paired device. Check the connected device before use.
