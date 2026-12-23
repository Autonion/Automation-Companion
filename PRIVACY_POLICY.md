# Privacy Policy for Autonion (Automation Companion)

**Last revised 23 December 2026**

This policy explains how **Autonion: Android Automation** (Automation Companion) handles your information. It covers the Android app version 1.2.0 and its connections to services you choose, including Autonion Agent 2.1.0. If you still use version 1.1.5, see [what changed](#earlier-versions).

You can build and run automations without an Autonion account. The app saves your work on your device. Some features send information to a paired computer, another app or a service provider. The app can also make automatic requests for updates, tutorials and diagnostics. You can [contact the developer](#contact-the-developer) about your information.

[Accessibility](#accessibility-service-api) · [Location](#location-and-background-access) · [Desktop and clipboard](#paired-computers-browser-extensions-and-clipboard) · [AI requests](#what-a-remote-assistant-may-receive) · [Delete data](#retention-and-removal)

## Sensitive permissions and your choices

Autonion requests access for the features you choose. You can review or revoke permissions in Android Settings. Revoking a permission can interrupt an active task or prevent a saved rule from running.

### Accessibility Service API

Autonion uses the Android AccessibilityService API for automation. While enabled, it can detect app and window changes in the background, inspect visible text, fields and control identifiers, take screen snapshots, and perform configured taps, swipes and text entry. For example, System Context can detect when a chosen app comes to the foreground. Gesture Recording, Flow Builder, UI Recognition AI, Visual Triggers, Omni-Chat and supported cross-device commands may also use this service.

**Flow Builder.** You can build flows manually on Android 7.0 and newer. On Android 11 and newer, **Record with assistance** uses Accessibility to find controls and propose steps. The recorder asks for separate approval before sending requests to a remote assistant. [What a remote assistant may receive](#what-a-remote-assistant-may-receive) depends on the mode you choose. You can record manually without sending requests to a model.

The point picker selects a target without tapping it. Approving a live test or tapping a highlight offered as a shortcut can act on the other app immediately. Replay follows the steps, conditions and repeat rules you saved.

**What can be saved.** Presets, drafts and flows can contain app identifiers, control labels, text, search terms, chat titles, message content and images. Avoid recording passwords or other secrets. You can turn off the service in Android’s Accessibility settings. This stops features that rely on it. Previously saved data remains until you remove it.

### Media Projection API (screen capture)

Autonion uses Android screen capture for features such as Image Match, Visual Triggers and screen recognition. Android may ask you to share an app or the display. Screen content can include personal information from the visible app. Check the capture scope and stop sharing when you finish.

Flow Builder uses temporary images on the phone to select, recognize and verify targets. It saves the crop for an image target and can keep a full screenshot if you select that option. Recorder requests to a language model use text and control descriptions. The recorder does not upload the screenshot or crop to the model. Images can be included in exported flows and backups you create.

### Location and background access

Opening the location editor does not read your position. Type coordinates or press the location button to request your current position. Autonion saves the coordinates and radius you choose and registers the boundaries with Google Play services. Precise location helps determine whether you are inside a boundary. Background location lets these rules respond to entry or exit when the app is closed or your screen is off. **Stop all** in Location Automations pauses the rules and keeps their settings. Delete the rules to remove the saved locations.

**Optional web map.** In 1.2.0, **Pick from Map** opens [the map website](https://geo-radius-picker.vercel.app/) in your browser without sending the coordinates or radius from your form. The site is hosted on Vercel, which receives the web request and your IP address. When the map loads, its code asks your browser for your current position. The browser may provide it if you grant or have already granted permission to the site. You can decline or revoke this permission in your browser and move the pin manually. The browser requests map tiles from OpenStreetMap. These requests can reveal your IP address and the area you view. See [Vercel’s privacy notice](https://vercel.com/legal/privacy-notice) and the [OpenStreetMap Foundation’s privacy policy](https://osmfoundation.org/wiki/Privacy_Policy).

Submitting **Search Address** sends the typed address to the map server, which uses Google Gemini to look up coordinates. This is separate from your assistant settings. Avoid private addresses. You can move the pin instead, or enter coordinates in Autonion without opening the website. Confirming a selection returns the latitude, longitude and radius to Autonion. If you choose the copy option, the link containing them goes to your clipboard. The site has no custom address history. The browser and external providers may retain request records under their own policies, including the [Gemini API terms](https://ai.google.dev/gemini-api/terms).

**Wi-Fi triggers.** A rule for any Wi-Fi network uses connection events without requesting location or reading the network name. To match a specific network, Autonion stores the name you enter with the rule and requests precise and background location access to identify the network, including when the screen is off. It can keep the matched network name in memory until disconnection. A named rule skips events when the name is unavailable.

### Contacts and SMS

In 1.2.0, you can enter a number or use Android’s picker to share a selected phone number. This version does not request access to your full address book. The saved automation includes the chosen numbers and message. Android’s SMS permission allows the action to send the message automatically when the trigger runs. Carrier charges may apply.

When the action runs, the phone sends the recipient number and message through your mobile carrier. The recipient, messaging apps and carrier may keep their own copies. A recorded message step can also store the recipient and text in the flow. On Android 14 and newer with Server LLM, visible labels sent for matching may include contact names or message previews.

## Other permissions and platform services

* **Storage and files.** Autonion stores presets, drafts, workflows, imported models and images in app storage. Older Android versions may require storage access. You choose import and export locations.
* **Floating controls and notifications.** Display over other apps lets Autonion show controls while you use another app. Notifications can show active services, status, playback progress and reminders. Your lock screen settings affect who can see them.
* **Installed apps.** Autonion reads installed app names, icons and package identifiers so you can choose targets and exclusions, including apps without a launcher icon. The picker builds the list on your phone. A selected app identifier can be saved in a flow, included in an export or shared as part of a desktop command or a control identifier sent to your Server LLM.
* **Scheduling and device controls.** Alarms, background services, wake locks and restart handling support the rules and sessions you enable. Configured actions may need access to change audio, display or Do Not Disturb settings. Screen-off Hardware Remote controls use silent audio while your session is active. Stop or disconnect ends the session.
* **Network and nearby devices.** Connection state and local network discovery help Autonion find and reconnect to a desktop. Direct connections may require additional Android local network permission.

### Age information from Google Play

For installations managed by Google Play, Autonion asks [Google Play](https://developer.android.com/google/play/age-signals/request-age-signals) which age sharing rules apply. If sharing is mandatory, Autonion checks your status automatically. If it is optional, you can start a check from **Age & Compliance**. You can decline optional sharing and continue using the app.

Google Play can provide an age range, the source of that range and parental approval status for significant app changes. Autonion uses these details for age-related protections and parental decisions. It does not use them for advertising, analytics, profiling or marketing. It does not request a date of birth, use a supervised installation identifier or send age information to the Desktop Agent or AI providers.

Autonion keeps the range and its source in memory. If Google Play reports a declined change, Autonion saves only the time it received that decision on this device. If Play is unavailable, Autonion can rely on that restriction for up to 24 hours. A new decision replaces it. The app removes old stored age details and installation identifiers when the updated main screen first opens.

## Connected services and data storage

### Where requests go

* **On-device model.** Your installed model processes prompts on the phone. You can import a model file or open a download link to [Hugging Face](https://huggingface.co/privacy), which can receive your IP address and the file requested. Some model engines report technical metrics as described below. The FAQ, manual recording and replay work without a language model. Other apps used by a flow may have their own network activity.
* **Server LLM.** The phone sends requests over HTTPS to a verified Autonion Agent, which forwards them to Ollama on that computer, or to a custom HTTPS server you select. The server can read the requests. All paired phones can use shared models while sharing is enabled. Turn off **Share local AI models** on the Agent or revoke a pairing to end that access. Check whether the host or the model you select forwards requests to another provider.
* **Cloud API.** Requests go to the provider or custom endpoint you select. This includes Ollama Cloud when configured as a Cloud API. If you use a routing service such as [OpenRouter](https://openrouter.ai/docs/guides/privacy/data-collection), it can also forward the request to the model provider. The app stores your API key on the phone and sends it to the configured endpoint for authenticated requests, including connection tests and **Load models**. Check the address before connecting. Typing a key alone does not send it.

### Paired computers, browser extensions and clipboard

**Cross-Device Sync** uses device names, the device model, software versions, network addresses, a persistent installation identifier and authentication data to pair and reconnect. A connected computer can receive commands, trigger conditions, selected app information and recent chat context. The Agent can return flow names, results and status. Hardware Remote sends the shortcuts you assign to the volume buttons.

**Desktop and browser tasks.** The Agent has its own AI settings. When you ask it to operate a desktop app or website, its configured model can receive the task, recent conversation, action history and information about the active window or page. This can include control labels, text from the browser extension and, if enabled and supported, a desktop screenshot. A cloud model configured on the computer can receive these details even if you use an on-device model on your phone. Check both devices before starting a task on a sensitive screen.

**Windows unlock.** The signed-in Agent and the Windows pre-login helper use encrypted WebSocket connections with separate certificates and credentials. The signed-in Agent supplies the helper certificate fingerprint to the phone. The helper can list and run saved unlock flows. It cannot share models or clipboard data.

**Sync clipboard.** On Android, this option starts off. While it is enabled and a desktop is connected, Autonion can read the current clipboard when the app returns to the foreground or the clipboard changes. Text can travel both ways. Supported images can travel from Android to Windows. Copied material may reach multiple connected devices. Disable sync before copying private information. A Clipboard step in a flow can still read or write text on the phone independently of sync.

**On Windows**, the running Agent can check clipboard text locally even when syncing is off. The switch controls transfers. Quit the Agent to stop its clipboard checks. The Agent’s in-memory Logs view can show desktop commands and, during sync, previews of up to 50 characters of transferred text. You can clear the logs or quit the Agent. Received images can remain in the Windows temporary folder as `autonion_clipboard_sync.png` or `autonion_clipboard_sync.jpg` until replaced or deleted. Turning off sync leaves existing copies and system clipboard history in place.

### Automatic checks and technical data

* **Text recognition.** Google ML Kit processes images on your device. It can send Google installation identifiers, app and device details, recognition events, image format and dimensions, processing times and errors for diagnostics and usage analytics. See [ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).
* **Local model metrics.** For models that use Google’s MediaPipe Tasks, prompts are processed on the phone. Google receives information about API use and performance to diagnose problems and improve MediaPipe. See [Google’s MediaPipe Tasks privacy notice](https://developers.google.com/edge/mediapipe/solutions/privacy).
* **App updates.** The app checks for updates through Google Play at startup. Google receives device metadata, app version and installed module and asset pack information to determine availability and download size. [Google describes encryption and a fixed retention period](https://developer.android.com/guide/playcore/in-app-updates#data-safety) for these checks.

### Video tutorials

When you open or return to Autonion with an internet connection, the app can automatically check the [public list of tutorials and the latest Agent version](https://autonion.github.io/autonion-config/tutorials-v1.json) on GitHub Pages. This can happen even if you never open a tutorial. The app normally checks at most once every 24 hours. It stores the last valid list and check time on your device. When your paired desktop connects, the phone compares versions locally to show an optional update reminder. Dismissing a reminder saves that version on your phone.

GitHub receives normal network information, including your IP address. [GitHub logs IP addresses for security](https://docs.github.com/en/pages/getting-started-with-github-pages/what-is-github-pages#data-collection). The catalog request uses the same public file for everyone. It includes no account identifier, viewing history, automation data, screen contents, clipboard text, chat messages or API key. GitHub also hosts [Autonion’s privacy policy](https://autonion.github.io/autonion-policies/) and receives the web request when you open that page.

When you choose to watch a video, Autonion opens the selected YouTube link in the YouTube app or your browser. [Google’s privacy policy](https://policies.google.com/privacy) applies to your use of YouTube.

### What a remote assistant may receive

In Flow Builder, remote assistants can receive instructions, replies, corrections and conditions you type. Requests can include the current step type, whether a suggestion is highlighted, the available editing options and counts of choices, approvals and rejections. Leave personal information out of typed requests. Automatic checks cannot identify every private detail.

With **Cloud API**, the phone matches controls. The recorder leaves the candidate list, screen labels, positions, view IDs and parent identifiers out of the requests it builds for the cloud. It checks typed prompts for some contact and messaging details. Text you type or paste may still contain personal information.

On Android 11–13, the recorder checks a temporary display capture on the phone and matches controls locally for all assistants. The recorder excludes control candidates from server requests on these versions. Your prompts, replies and step progress can still go to your chosen assistant.

On Android 14 and newer, **Server LLM** can receive a target name and a shortlist of visible labels, roles, positions and identifiers. These can reveal the app being used, names, message previews and other sensitive information. This also applies when the server is a computer you own.

**Omni-Chat** can include your message, recent conversation history and excerpts from Autonion’s help files in a request. Desktop commands can include a summary and recent messages so the Agent can follow references to earlier steps. If you switch assistants, a new provider can receive earlier messages from the same conversation. Start a new chat before switching if you want to keep the conversations separate.

Browsing the FAQ works locally. **Ask my assistant in chat** uses your selected assistant. A provider help link opens the provider’s site without attaching your chat or API key. You decide what to submit there. Check the terms of your chosen provider, such as [OpenAI](https://openai.com/privacy/), [Google Gemini](https://ai.google.dev/gemini-api/terms) or [Ollama](https://ollama.com/privacy), for how it handles requests and retains data.

### Earlier versions

Version 1.1.5 can request permission to read your contacts when you choose SMS recipients. Opening the map can include existing coordinates and radius in the website address. The browser or host may retain that URL.

Earlier Semantic Automation requests to remote models can contain the active app identifier, visible screen text and control descriptions alongside your goal and recent steps. Version 1.1.5 can use unencrypted network connections to a desktop or local Ollama server. Others on the network could read data sent over those connections, including synced clipboard contents. Until you update, you can avoid these transfers by using manual location entry, keeping desktop sync off and choosing on-device processing.

### Retention and removal

* **Drafts, flows and images.** Autonion saves unfinished recordings on the phone. Saving a flow replaces its draft. Discard a draft in **Flow Builder → Drafts** to remove unsaved changes, or delete a saved flow from its card to remove it and its draft. Shared images can remain while other items refer to them. You can clear remembered controls for an app where the recorder offers this option.
* **Chat and settings.** Starting a new chat clears the active conversation context. Delete past conversations from chat history to remove saved messages. Presets, rules, imported models, pairings and settings can remain until removed or cleared. To revoke a cloud API key, use the provider’s controls as well.
* **Execution logs.** Debugger entries can include timestamps, feature names, actions, target descriptions, results and errors. The app attempts to remove entries older than seven days when it writes a new entry. Older entries can remain between writes. You can clear logs by category in Debugger.
* **Local storage.** Android’s **Clear storage** for Autonion removes app data on that device, including settings and saved work. To end desktop access, disconnect and remove the pairing on both devices. Clearing phone storage does not clear the Agent, browser history, clipboard history or third-party records.
* **Backups and exports.** Autonion disables Android’s automatic app backup. Backups you create can include the selected presets, flows and images. Including the database can also copy chat history, automation rules and execution logs. The built-in backup excludes the cloud credential and device trust stores. Backup password protection is optional. Treat exports and unprotected backups as readable by anyone who can open them. Delete files separately from any folders, storage services or devices where you saved or shared them.
* **External services.** Removing local data does not withdraw information already sent. Providers set their own retention periods. Use their privacy controls or contact them to request deletion.

## Sharing and support

We do not sell, trade or rent your personal information. The features above can share data with your chosen apps, paired devices, AI providers, your carrier and message recipients. Google, GitHub, hosting providers and map services also process the technical or location-related requests described above.

If you contact the developer by email, your email address, message and attachments are used to respond and investigate the issue. Correspondence can remain in the support mailbox for follow-up. You can request deletion using the address below. A public GitHub issue is visible to others and can remain online after it closes. Use email for private requests. Leave passwords, API keys, personal messages and sensitive screenshots out of reports.

## How your information is protected

Autonion 1.2.0 uses HTTPS for remote model requests and verifies the identity of a paired desktop. The destination can read what it receives. Check the destination, compare pairing codes and remove devices you no longer trust.

The Android app uses Keystore-backed encrypted preferences for cloud settings and the current Agent connection credentials. If secure storage is unavailable, Autonion cannot save new cloud settings. When encrypted storage opens, it migrates or removes older plain cloud entries. Some device identifiers and legacy pairing records can use app-private preferences without additional encryption. Protect your devices and any backup files you create.

## Source code

You can review the [Android app](https://github.com/Autonion/Automation-Companion), [Desktop Agent](https://github.com/Autonion/Autonion-Agent) and [related projects](https://github.com/Autonion) on GitHub. Each repository describes its license.

## Children’s privacy

Autonion is intended for people aged 13 and over. We do not knowingly collect personal information from children under 13. If you believe a child has sent personal information to the developer, contact us to request its removal. When Google Play reports a declined parental decision, the app restricts access. See [Age information from Google Play](#age-information-from-google-play).

## Your privacy choices and rights

Depending on where you live, you may have rights to access, correct or delete personal information, or to object to or restrict its processing. For information held by the developer, [send a request by email](#contact-the-developer). For data stored on your devices, see [Retention and removal](#retention-and-removal). For copies held by a provider you chose, use its privacy controls.

## Policy changes

We publish changes on this page and update the revision date above.

## Contact the developer

For privacy questions and requests, email the developer of Autonion at <gurupreetam.ai@gmail.com>. Include the feature involved and what you would like to review, correct or remove. Please leave out sensitive details.
