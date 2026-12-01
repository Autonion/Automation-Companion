# Automation Companion

![Android 7.0+ (API 24)](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?logo=android&logoColor=white)
![No Root Required](https://img.shields.io/badge/Root-Not%20Required-blue)
![License: PolyForm NC 1.0](https://img.shields.io/badge/License-PolyForm%20NC%201.0-orange)

Autonion turns everyday Android tasks into automations. Set a battery reminder, replay a sequence of gestures, or build a flow that waits for a button to appear before tapping it. These workflows run on the phone without root—using Android's Accessibility Service (and screen capture or overlay permissions only for features that need them). You can also describe a task in chat or use your phone as a presentation remote for a paired Windows PC.

[Get Autonion on Google Play](https://play.google.com/store/apps/details?id=com.autonion.automationcompanion) · [Screenshots](#screenshots) · [Watch demos on YouTube](https://www.youtube.com/@autonion-automationcompanion) · [Build from source](docs/getting-started.md#build-from-source) · [Browse all features](docs/features.md)

![Autonion home screen and five capabilities: cross-device automation, workflows, UI recognition, scheduled automations and Omni-Chat](docs/images/feature-graphic.png)

## What you can do

| Open in Autonion | What you can do there |
| --- | --- |
| **Gesture Recording** | Place taps, long presses and swipes over the app you want to control. Edit timing, save a named preset, and replay it a set number of times. |
| **Flow Builder** | Connect nine kinds of nodes on a zoomable canvas. Launch an app, recognize a target, branch on the result, read the clipboard, or enter text. Export a single flow with its images for use on another device. [Watch the walkthrough](https://youtu.be/91rrlWK0Gyk) |
| **UI Recognition AI** | Capture a screen, select a control or a piece of text, and save steps that look for it again on replay. The Flow Builder version also supports accessibility-only matching. |
| **Visual Triggers** | Draw regions around images to watch for. Set a match threshold and search area per region, track a moving target, or tap several matches together. |
| **System Context** | Run actions on location, time, battery level, Wi-Fi or app changes. Actions include notifications, SMS, volume and Do Not Disturb, display settings, launching an app and opening its info page. |
| **Omni-Chat** | Open the floating button on Home for the offline FAQ. Connect an AI engine to type commands, ask questions about the app, set repeating actions, and follow guided walkthroughs. |
| **Semantic Automation** | Describe a multi-step task. The agent reads the current interface, chooses an action and checks what changed. Choose an on-device model, an Ollama server on your network, or a cloud API. |
| **Cross-Device Sync** | Pair a Windows PC to run and monitor desktop flows, send commands, sync copied text, or map the phone’s volume buttons to desktop keys. |
| **Debugger** | Inspect timestamped execution logs by feature and severity. Open an entry to see which component reported it. |

### Try a first automation

Open **System Context → Time of Day → New Automation**. Pick a time a few minutes ahead, turn off **Repeat Daily**, and enable **Show Notification**. Give it a title and message, then tap **Save Automation**. This runs locally without an AI model or a PC. [First-run instructions and permissions](docs/getting-started.md#try-a-one-time-reminder)

### Choose where AI runs

Gesture presets, flows, system triggers, image matching, OCR and the FAQ run on the phone. For chat and semantic tasks, **On-Device SLM** runs an imported model locally, **Server LLM** uses your Ollama host, and **Cloud API** sends prompts and relevant context to the provider you configure. The home menu also has excluded-app controls and selective backup and restore with optional password encryption. [AI setup](docs/getting-started.md#connect-an-ai-engine) · [Privacy policy](PRIVACY_POLICY.md)

### Connect a PC or browser

Cross-Device Sync discovers the Desktop Agent on the same local network. Pair using the six-digit PIN shown on your PC. The **Flows** tab runs workflows saved on that PC. If you configure the Windows pre-login helper, it can also serve unlock flows. For web tasks, the desktop extension (Chrome/Edge) and Android extension (**Kiwi**, **Lemur**, or **Firefox Nightly**) let the agent identify and act on page elements. [Windows Desktop Agent](https://github.com/Autonion/Autonion-Agent) · [Desktop browser extension](https://github.com/Autonion/Autonion-Extension) · [Android browser extension](https://github.com/Autonion/Autonion-Android-Extension)

## Screenshots

<table>
  <tr>
    <td width="50%"><strong>Home</strong><br><a href="docs/images/1.png"><img src="docs/images/1.png" alt="Autonion home screen with Gesture Recording, UI Recognition AI, Visual Triggers and Flow Builder"></a></td>
    <td width="50%"><strong>Omni-Chat</strong><br><a href="docs/images/8.png"><img src="docs/images/8.png" alt="FAQ and Chat tabs with a question about using cross-device automation"></a></td>
  </tr>
  <tr>
    <td><strong>UI Recognition AI</strong><br><a href="docs/images/2.png"><img src="docs/images/2.png" alt="Calculator buttons outlined as detected elements, with an action menu for a selected button"></a></td>
    <td><strong>Visual Triggers</strong><br><a href="docs/images/3.png"><img src="docs/images/3.png" alt="A visual trigger preset that matches the plus button in Notes and assigns it a tap"></a></td>
  </tr>
  <tr>
    <td><strong>Flow Builder</strong><br><a href="docs/images/4.png"><img src="docs/images/4.png" alt="A workflow connecting image matching, app launches, text input and a swipe gesture"></a></td>
    <td><strong>System Context</strong><br><a href="docs/images/5.png"><img src="docs/images/5.png" alt="Trigger picker showing location, battery level, time of day, Wi-Fi and app changes"></a></td>
  </tr>
  <tr>
    <td><strong>Cross-Device Sync</strong><br><a href="docs/images/6.png"><img src="docs/images/6.png" alt="A connected device in the Devices tab with text clipboard sync enabled"></a></td>
    <td><strong>Hardware Remote</strong><br><a href="docs/images/7.png"><img src="docs/images/7.png" alt="Volume Up and Volume Down mapped to the right and left arrow keys on a PC"></a></td>
  </tr>
</table>

## Documentation

| For | Read |
| --- | --- |
| Installation, a first run, or a local build | [Getting started](docs/getting-started.md) |
| Triggers, actions, presets and feature limits | [Feature guide](docs/features.md) |
| In-app help and companion setup | [Bundled Android guide](app/src/main/assets/knowledge/android_app_guide.md) and [Desktop Agent guide](app/src/main/assets/knowledge/desktop_agent_guide.md) |
| Code layout, runtime services and data storage | [Project overview](docs/PROJECT_OVERVIEW.md) |
| Background on the shared action system | [Action quick reference](ACTIONS_QUICK_REFERENCE.md) and [refactoring notes](ARCHITECTURE_REFACTORING.md) |

## Development

The app is a single Kotlin/Jetpack Compose Android module with Room storage, on-device ML and a native C++/OpenCV matcher. It runs on Android 7.0 (API 24) and later. The build compiles against SDK 37 and targets SDK 36. For contributions, start a feature branch from `master` and include verification steps in your pull request. [Build and test instructions](docs/getting-started.md#build-from-source) · [Pull request template](.github/PULL_REQUEST_TEMPLATE.md)

## License

[PolyForm Noncommercial License 1.0.0](LICENSE)
