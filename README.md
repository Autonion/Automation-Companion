<h1>
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="56" align="absmiddle" alt="Autonion logo" />
  Autonion - Automation Companion
</h1>

<p>
  <a href="https://play.google.com/store/apps/details?id=com.autonion.automationcompanion"><img src="https://img.shields.io/badge/Google%20Play-Get%20Autonion-0E7490?logo=googleplay&logoColor=white" alt="Get Autonion on Google Play" /></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-238636?logo=android&logoColor=white" alt="Android 7.0+ (API 24)" />
  <img src="https://img.shields.io/badge/Root-Not%20Required-2563EB" alt="No Root Required" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-PolyForm%20NC%201.0-6D28D9" alt="License: PolyForm NC 1.0" /></a>
</p>

Autonion turns everyday Android tasks into automations. Set a battery reminder, replay a sequence of gestures, or build a flow that waits for a button to appear before tapping it. These workflows run on the phone without root—using Android's Accessibility Service (and screen capture or overlay permissions only for features that need them). You can also describe a task in chat or use your phone as a presentation remote for a paired Windows PC.

[Screenshots](#screenshots) · [Watch demos on YouTube](https://www.youtube.com/@autonion-automationcompanion) · [Build from source](docs/getting-started.md#build-from-source) · [Browse all features](docs/features.md)

## Screenshots

<table>
  <tr>
    <td width="25%" valign="top"><a href="docs/images/1.png"><img src="docs/images/1.png" width="100%" alt="Choose a tool to record gestures, build a flow or set up an automation."></a><br><strong>Home</strong></td>
    <td width="25%" valign="top"><a href="docs/images/2.png"><img src="docs/images/2.png" width="100%" alt="The request “Open YouTube and play focus music” and the option to show a step on screen."></a><br><strong>Record with assistance</strong></td>
    <td width="25%" valign="top"><a href="docs/images/3.png"><img src="docs/images/3.png" width="100%" alt="Connected steps open YouTube, search for focus music and retry an image match."></a><br><strong>Flow Builder</strong></td>
    <td width="25%" valign="top"><a href="docs/images/4.png"><img src="docs/images/4.png" width="100%" alt="Three numbered markers and a swipe arrow beside the recording toolbar."></a><br><strong>Gesture Recording</strong></td>
  </tr>
  <tr>
    <td width="25%" valign="top"><a href="docs/images/5.png"><img src="docs/images/5.png" width="100%" alt="The Start button on a 25-minute focus timer selected as a tap target."></a><br><strong>Screen Understanding</strong></td>
    <td width="25%" valign="top"><a href="docs/images/6.png"><img src="docs/images/6.png" width="100%" alt="A crop around a music player’s Play button saved as an image target."></a><br><strong>Visual Triggers</strong></td>
    <td width="25%" valign="top"><a href="docs/images/7.png"><img src="docs/images/7.png" width="100%" alt="Location, battery level, time of day, Wi-Fi and app triggers, with quick-start examples."></a><br><strong>System Context</strong></td>
    <td width="25%" valign="top"><a href="docs/images/8.png"><img src="docs/images/8.png" width="100%" alt="An encrypted connection to Studio PC, Hardware Remote and the clipboard switch."></a><br><strong>Cross-Device Sync</strong></td>
  </tr>
</table>

## What you can do

**Flow Builder works on every Android version Autonion supports (Android 7.0 and newer).** Open **Home → Flow Builder** to create, edit and run flows by connecting nodes on the canvas.

**Semantic Automation has moved into Flow Builder as Record with assistance.** Tap **Trace** in the editor toolbar to describe a task or show a step on screen. Recording and replaying assisted steps require Android 11 or newer.

[Record a guided flow](docs/getting-started.md#record-a-guided-flow) · [Show a step on screen](docs/getting-started.md#show-me-on-screen)

| Open in Autonion | What you can do there | Demo |
| --- | --- | --- |
| **Gesture Recording** | Place taps, long presses and swipes over the app you want to control. Edit timing, save a named preset, and replay it a set number of times. | [Watch](https://youtu.be/9Oy_GG5JbKM) |
| **Flow Builder** | Connect nine types of nodes on the canvas. Choose what happens when a target appears or goes missing, including how long to wait and when to retry. | [Watch](https://youtu.be/91rrlWK0Gyk) |
| **UI Recognition AI** | Capture a screen, select a control or a piece of text, and save steps that look for it again on replay. The Flow Builder version also supports accessibility-only matching. | [Watch](https://youtu.be/2dTMgr4hKRc) |
| **Visual Triggers** | Draw regions around images to watch for. Set a match threshold and search area per region, track a moving target, or tap several matches together. | [Watch](https://youtu.be/zRNgHQE_CGQ) |
| **System Context** | Run actions on location, time, battery level, Wi-Fi or app changes. Actions include notifications, SMS, volume and Do Not Disturb, display settings, launching an app and opening its info page. | [Watch](https://youtu.be/-0E6HDqMrvQ) |
| **Omni-Chat** | Open the floating button on Home for the offline FAQ, device commands and guided walkthroughs. Connect an AI engine for assisted suggestions and chat. | [Watch](https://youtu.be/EnItA5BEKrU) |
| **Cross-Device Sync** | Pair a Windows PC to run and monitor desktop flows, send commands, sync text both ways, send clipboard images to Windows, or map the phone’s volume buttons to desktop keys. | [Watch](https://youtu.be/8lM1ibF_swM) |
| **Debugger** | Inspect timestamped execution logs by feature and severity. Open an entry to see which component reported it. | — |

### Try a first automation

Prefer a video? Open **Settings → Help & feedback → Video tutorials** in Autonion. Videos open on YouTube. The **Earlier version** section keeps older demos available when the controls have changed.

> [!TIP]
> You can test your first automation locally in under a minute without an AI model or a PC:
> 1. Open **System Context → Time of Day → New Automation**.
> 2. Pick a time a few minutes ahead, turn off **Repeat Daily**, and enable **Show Notification**.
> 3. Enter a title and message, then tap **Save Automation**.
>
> See [first-run instructions and permissions](docs/getting-started.md#try-a-one-time-reminder) for exact permission prompts.

### Choose where AI runs

You can build flows, point to controls, replay saved steps and read the FAQ without a language model. An optional assistant can suggest steps during recording. You decide which steps to keep. A control labelled **Save and tap**, or a highlight explicitly offered as a shortcut, performs a real tap immediately. Review the graph before running it.

| Mode | Where inference runs | What to expect |
| --- | --- | --- |
| **On-Device SLM** | On the phone | A compatible installed model processes requests locally. |
| **Server LLM** | On the configured Ollama host | Choose a paired Agent with **Share local AI models** enabled or a custom HTTPS server. Requests leave the phone. |
| **Cloud API** | At your selected provider or custom endpoint | The provider receives the request and relevant context for the feature you use. |

For recording, Accessibility reads visible controls and performs the actions you approve. Remote assistants may receive prompts, replies, condition descriptions and recording progress. With Cloud API, the phone matches controls. On Android 11–13, the phone also matches controls for Ollama. On Android 14 and newer, Ollama can receive candidate control details, including personal text. Flow Builder processes images locally. Drafts, saved flows, backups and exports may contain text and images. [What the recorder uses](docs/features.md#recording-data-and-models)

Settings also includes **Excluded Apps** (with Banking and Strict Security modes) and selective **Backup & Restore** with optional password encryption. [AI setup](docs/getting-started.md#connect-an-ai-engine) · [Privacy policy](PRIVACY_POLICY.md)

### Connect a PC or browser

Connect both devices to the same local network. In Cross-Device Sync, tap **Choose desktop** on Android 17 or later, or select the automatically discovered PC on earlier versions. Compare the security codes before entering the six-digit PIN on Android. Use Autonion 1.2.0 for Android with Agent 2.1.0. Pair again once if upgrading from an older unencrypted Agent. For Windows remote unlock, connect while signed in once after updating so the phone can verify the unlock service. The **Flows** tab runs workflows saved on that PC, and a configured Windows pre-login helper can also serve unlock flows. For web tasks, the desktop extension (Chrome/Edge) and Android extension (**Kiwi**, **Lemur**, or **Firefox Nightly**) let the agent identify and act on page elements.

[Windows Desktop Agent](https://github.com/Autonion/Autonion-Agent) · [Desktop browser extension](https://github.com/Autonion/Autonion-Extension) · [Android browser extension](https://github.com/Autonion/Autonion-Android-Extension)

## Documentation

| For | Read |
| --- | --- |
| Installation, a first run, or a local build | [Getting started](docs/getting-started.md) |
| Triggers, actions, presets and feature limits | [Feature guide](docs/features.md) |
| In-app help and companion setup | [Bundled Android guide](app/src/main/assets/knowledge/android_app_guide.md) and [Desktop Agent guide](app/src/main/assets/knowledge/desktop_agent_guide.md) |
| Code layout, runtime services and data storage | [Project overview](docs/PROJECT_OVERVIEW.md) |
| Updating YouTube links and rolling back changes | [Tutorial maintenance](docs/tutorials.md) |
| Background on the shared action system | [Action quick reference](ACTIONS_QUICK_REFERENCE.md) and [refactoring notes](ARCHITECTURE_REFACTORING.md) |

## Development

The app is a single Kotlin/Jetpack Compose Android module with Room storage, on-device ML and a native C++/OpenCV matcher. It runs on Android 7.0 (API 24) and later. The app compiles against and targets Android 17 (API 37). For contributions, start a feature branch from `master` and include verification steps in your pull request. [Build and test instructions](docs/getting-started.md#build-from-source) · [Pull request template](.github/PULL_REQUEST_TEMPLATE.md)

## License

[PolyForm Noncommercial License 1.0.0](LICENSE)
