# Getting started with Automation Companion

Install **Autonion** on an Android 7.0 (API 24) or newer device and complete the first-launch onboarding. You can try the reminder below or browse **Home → Omni-Chat → FAQ** before connecting an AI engine or pairing a PC. [Get Autonion on Google Play](https://play.google.com/store/apps/details?id=com.autonion.automationcompanion)

To watch a demo, open **Settings → Help & feedback → Video tutorials** and choose a feature. You can browse the list offline. Watching a video on YouTube requires internet access. If a video mentions **Semantic Automation**, look for **Record with assistance** in Flow Builder on Android 11 or later.

## Try a one-time reminder

1. In Android’s app settings for Autonion, allow notifications so the reminder will be visible.
2. From Home, open **System Context → Time of Day → New Automation**.
3. Choose a time a few minutes ahead and turn off **Repeat Daily**.
4. Under **Automations**, turn on **Show Notification**. Enter a title such as “Stretch break” and a message such as “Time to stand up.” Leave the notification type at its default.
5. Tap **Save Automation**. The new entry appears in **Time-of-Day Automations**. When it runs, look for your notification, then open **Home → Debugger → System Context** to inspect the event.

If delivery is late, check Autonion’s **Alarms & reminders** access in Android Settings. The scheduler uses an inexact alarm when exact alarms are unavailable.

## Permissions by feature

Autonion explains permissions as you use the features that need them. Android Settings labels can vary by device.

| When you want to… | Access used |
| --- | --- |
| Replay gestures, inspect exposed controls or detect which app is in front | Enable Autonion’s accessibility service in Android Settings. |
| Place gesture markers or use floating playback and stop controls | Allow **Display over other apps**. |
| Match images, recognize screen text or capture a preset | Approve Android’s screen capture (MediaProjection) prompt. A flow using only UI Attribute matching can run from accessibility data. |
| Choose a place | Type coordinates, tap **Use precise location**, or choose **Pick from Map**. The browser opens without your coordinates or radius. Confirm the pin and radius to fill the form. The website's optional address search uses Google Gemini. |
| Trigger on a location | Allow precise and background location and turn on Location for geofencing. |
| Trigger on Wi-Fi | Leave **Wi-Fi name (SSID)** blank for any network. A specific name requires precise and background location access and the device’s Location switch. |
| Deliver timed actions and show notifications | Allow notifications for visible alerts. Exact alarm access controls scheduling precision. |
| Change display settings or Do Not Disturb | Allow **Modify system settings** for brightness, auto-rotate and screen timeout. The audio and Do Not Disturb controls request notification policy access. |
| Send a configured SMS | Allow SMS sending for the action. Enter numbers separated by semicolons or choose **Add from contacts**. Android shares your selection without granting general access to contacts. Carrier charges may apply. |

The home menu includes **Excluded Apps** and **Backup & Restore**. [Feature guide](features.md#debugger-backup-and-settings) · [Privacy policy](../PRIVACY_POLICY.md)

## Connect an AI engine

**Flow Builder** lets you build and run flows manually on Android 7.0 and newer. **Semantic Automation** now appears inside the editor as **Record with assistance**. Recording and replaying assisted steps require Android 11 or newer. Tap **Trace** in the editor toolbar to start recording.

For model suggestions, open the model picker or **Connect assistant**, then **Assistant settings**. You can also configure models in Omni-Chat. **Show me on screen**, **Choose an app manually**, the offline FAQ and replay of a recorded flow work without a language model.

- **On-Device SLM.** Open the model manager from the recorder and choose on-device inference. Download or select a compatible model file, import it, and select it as active in local mode. Once loaded, inference runs on your phone. The manager supports GGUF and legacy MediaPipe model files.
- **Server LLM.** Run Ollama with an installed local model on your PC. Pair the PC in Cross-Device Sync. In Autonion Agent open Connect and turn on Share local AI models. On Android choose Server LLM in Assistant settings or Omni-Chat, select your paired PC and pick a model. Keep Ollama on localhost. Turn off **Expose Ollama to the network** in Ollama Settings. If you previously changed `OLLAMA_HOST`, set it to `127.0.0.1:11434` on the PC and restart Ollama. Existing direct LAN clients will need a different connection. [Ollama network settings](https://docs.ollama.com/faq) You can also enter a trusted HTTPS Ollama base URL without the Agent. Saved HTTP addresses are blocked.
- **Cloud API.** Read the privacy notice and decide whether to continue. Choose the provider and verify the HTTPS endpoint before entering a key. **Load models** and connection tests send the key to the displayed server. Select or enter the model and save the configuration. Provider charges and limits may apply.

Ollama and cloud requests leave the phone. The endpoint can receive what you type, the step type and recording progress. With Cloud API, controls are matched on your phone. On Android 11–13, control matching stays on the phone for Ollama too. On Android 14 and newer, Ollama can receive visible control details containing personal text. Review the destination before asking for help or authorizing a screen search. [Recording data and models](features.md#recording-data-and-models)

### Record a guided flow

1. On Android 11 or newer, open **Home → Flow Builder**. Create a flow or open an existing one, then tap Trace. If you see several endpoints, select where to append the new steps.
2. With an assistant configured, enter “Open YouTube and go to Shorts” and tap **Ask assistant**. If you chose a remote model, check the destination in **Share with this assistant?** before allowing it for this recording. Check the proposed app and steps. Review the Accessibility notice. Approving the launch opens the app and sets Start in a new flow.
3. Review the proposed control in the expanded panel. **Retry search** looks again without adding a node. If needed, use the manual target picker. Choose **Screen Understanding** for an identifiable control or **Image Match** for a crop when those options are offered.
4. If the panel invites you to tap the highlight, doing so **saves the step and taps the app immediately**. A button labelled **Save and tap** or **Save, tap and continue** also performs the action. Use **Save only** when offered if you only want to record it. Never try a step whose immediate effect you do not want.
5. Finish the recording, inspect the connected nodes and choose **Save**. **Run** follows the configured steps and conditions. Use **Stop** to end a run.

### Show me on screen

1. Leave the description empty or keep a partial request. Choose **Show me on screen**. Recording uses Android Accessibility to read visible controls and perform approved interactions. Review the notice even if you already enabled the service. Choose **Cancel** to keep the setup open without starting the recorder. If you need to enable the service in Android Settings, return to the recorder to continue.
2. Open the app and navigate to a non-sensitive screen. Tap the floating Trace face and choose **Point on screen**. Touch a target such as a Bookmarks button. This picker selects the target without activating it. You can also describe a step in the reply field.
3. Choose **Tap once** or describe what should happen. Confirm the match method. For **Image Match**, review Android’s screen-sharing prompt and crop just the distinguishing part of the target.
4. In a new flow, choose **Review start**. Decide whether you will open the screen yourself, launch the app from Start, or teach the navigation steps first. Save the step. Your browsing between selections is not recorded as a sequence of taps.
5. Navigate to the next screen if necessary. Choose **Add next step** or describe it. Use **Add condition** on eligible steps. Repeat until you choose **Finish and review flow**.
6. If a watch should tap on every appearance until stopped, it has no normal next step. Choose **Set a limit and add a step** and enter the number of taps if you want to continue. An unlimited retry on a missing target can still continue on success.

To come back later, choose **Keep draft** when leaving an unfinished recording. Open **Flow Builder → Drafts**, check the app, node count and date, then tap the draft to resume. Discarding a draft removes its unsaved changes and keeps any saved version.

### Handle a missing image

For a Bookmarks icon that sometimes loads late, save a single tap and choose **Add condition**. Describe what to do on a miss and review the proposed branch. For example, “If the image is missing, open Notes” requires you to confirm which installed app to use. A blocked capture or an ambiguous match is not a verified miss.

| When the image is missing | What happens |
| --- | --- |
| “Wait 2 seconds” | The flow waits once and continues along that path. |
| “Wait 2 seconds and retry” | The flow waits and checks the image one more time. |
| “Retry 3 times” | The flow makes up to three more checks after the initial search. |
| “If the image is missing, swipe down every 3 seconds” | The interval sets the timing. Enter the retry count when asked or choose **Until found or stopped**. Review the swipe direction before saving. |
| **Until found or stopped** | Repeat the configured recovery and check again. A match continues on the success path. **Stop** ends the run. |

After a swipe, the flow checks fresh frames before tapping the image at its latest stable position. A slow screen can extend the interval. If the image keeps moving or matches multiple locations, the flow stops without tapping.

[Android app guide](../app/src/main/assets/knowledge/android_app_guide.md#record-with-assistance)

## Pair a Windows PC

1. Use Autonion 1.2.0 with Agent 2.1.0. To update Windows, quit the Agent from its tray icon, run the installer over the existing installation and open the Agent. Connect it and the Android device to the same local network. [Desktop Agent releases](https://github.com/Autonion/Autonion-Agent/releases)
2. Open **Cross-Device Sync → Devices** on the phone and turn on **Cross-Device Sync**. On Android 17 or later, tap **Choose desktop** and select your PC in the system picker. On earlier versions, select it from the automatically discovered devices. When pairing, compare the security codes on both screens. Cancel if they differ. Enter the six-digit PIN only after verifying a match. Pair again if you upgraded from a legacy connection.
3. When the PC shows **Connected**, open **Flows** to see flows saved on the PC, or use **Ask** to send a desktop command. Under **Devices**, optional **Sync clipboard** shares text in both directions and can send images from Android to Windows. Turn it off before copying sensitive content.
4. For browser page controls, use the extension for the device running the browser. [Desktop browser extension](https://github.com/Autonion/Autonion-Extension) · [Android browser extension](https://github.com/Autonion/Autonion-Android-Extension)

If an already paired PC appears offline after updating Autonion on Android 17, use **Choose desktop** to select it again. This restores access to the selected Agent without granting broad local network access.

For Windows unlock, connect once while signed in after the update. The phone uses that connection to verify the separate Windows helper. When **Devices** shows **Unlock service · Encrypted**, open **Flows** to run a configured unlock flow. Open the signed-in Agent for Rules, Ask, clipboard sync, Hardware Remote or Ollama. [Desktop Agent guide](../app/src/main/assets/knowledge/desktop_agent_guide.md)

## Build from source

| Requirement | Project configuration |
| --- | --- |
| Git and Git LFS | The OpenCV SDK and the MiniLM ONNX asset are stored in LFS. |
| Android Studio and Java | Use a Studio version compatible with the repository’s Android Gradle Plugin. Java source/target is 17. CI starts the wrapper with JDK 17, and the checked-in Gradle daemon criteria request JetBrains JDK 21. Allow Gradle to provision that runtime or provide it locally. |
| Android SDK | Install Platform 37 to compile. The app targets API 37 and runs on API 24+. Install platform-tools to deploy to a device. |
| Native tools | In SDK Manager → SDK Tools, install **NDK (Side by side)** and **CMake 3.22.1**. The app uses the Android Gradle Plugin’s default NDK version. |
| Gradle | Use the checked-in wrapper. The first sync needs access to the dependency repositories. |

Initialize Git LFS before cloning. Open the resulting `Automation-Companion` directory, which contains `settings.gradle.kts`.

```sh
git lfs install
git clone https://github.com/Autonion/Automation-Companion.git
cd Automation-Companion
git lfs pull
```

In Android Studio, let Gradle sync, select the **app** run configuration and an emulator or device, and press **Run**. For a terminal build, make the Android SDK available via `ANDROID_HOME` or `sdk.dir` in your local `local.properties`.

**Windows PowerShell**

```powershell
.\gradlew.bat :app:assembleDebug
```

**macOS or Linux**

```sh
sh gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. To install directly on a connected test device, run the same wrapper with `:app:installDebug`. If CMake cannot read OpenCV’s configuration, or MiniLM fails to load in a fresh checkout, run `git lfs pull` and rebuild. [App build configuration](../app/build.gradle.kts) · [Daemon JVM criteria](../gradle/gradle-daemon-jvm.properties)

## Tests and CI

Pass these tasks to the same wrapper you used for the debug build.

| Gradle task | What it checks or produces |
| --- | --- |
| `:app:testDebugUnitTest` | Debug JVM unit tests. |
| `:app:connectedDebugAndroidTest` | Instrumented tests on a connected Android device or emulator. |
| `:app:lint` | Android lint report. |
| `:app:assembleRelease :app:bundleRelease` | Optimized release APK and app bundle, with matching R8 reports under `app/build/outputs/mapping/release/`. |

GitHub Actions runs on pushes to any branch and on pull requests targeting `master`. It builds debug and release artifacts, runs unit tests, and invokes lint and optional detekt as non-blocking steps. A successful run uploads the debug APK and the optimized release outputs with their R8 mapping. [Android CI workflow](../.github/workflows/ci.yml)

Two targeted checks have separate instructions. The cross-device regression runner exercises pairing, reconnection and desktop flow handling with simulated peers. The release smoke check verifies selected classes from an optimized APK on an Android device using that build’s mapping file. [Cross-device checks](../tools/cross_device_regression/README.md) · [Release smoke check](../tools/release-smoke/README.md)

For a source change, start a feature branch from `master` and open the pull request against `master`. Link the issue, describe how to verify the change, and get a reviewer’s approval before merging. [Project overview](PROJECT_OVERVIEW.md) · [Pull request template](../.github/PULL_REQUEST_TEMPLATE.md)
