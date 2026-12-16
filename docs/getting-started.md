# Getting started with Automation Companion

Install **Autonion** on an Android 7.0 (API 24) or newer device and complete the first-launch onboarding. You can try the reminder below or browse **Home → Omni-Chat → FAQ** before connecting an AI engine or pairing a PC. [Get Autonion on Google Play](https://play.google.com/store/apps/details?id=com.autonion.automationcompanion)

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
| Trigger on a location | Allow precise location and background location for geofencing. Reading a connected Wi-Fi network’s name may also require location access. |
| Deliver timed actions and show notifications | Allow notifications for visible alerts. Exact alarm access controls scheduling precision. |
| Change display settings or Do Not Disturb | Allow **Modify system settings** for brightness, auto-rotate and screen timeout. The audio and Do Not Disturb controls request notification policy access. |
| Send a configured SMS or choose a recipient | Allow the SMS and contacts permissions requested by the action picker. |

The home menu includes **Excluded Apps** and **Backup & Restore**. [Feature guide](features.md#debugger-backup-and-settings) · [Privacy policy](../PRIVACY_POLICY.md)

## Connect an AI engine

In Flow Builder, choose **Record with assistance** → **Assistant settings**, or open the settings in Omni-Chat. You can use the offline FAQ, build a graph and record manually without a model.

- **On-Device SLM.** Open the model manager from the recorder and choose on-device inference. Download or select a compatible model file, import it, and select it as active in local mode. Once loaded, inference runs on your phone. The manager supports GGUF and legacy MediaPipe model files.
- **Server LLM.** Run Ollama on a computer with a model installed. Make the server reachable on your local network, enter that computer’s LAN address in Autonion’s server settings, connect, and select a model.
- **Cloud API.** Review the cloud consent prompt. Choose a provider, enter your API key and choose a model. A custom provider also needs its OpenAI-compatible endpoint. This mode sends the prompt and relevant context to that provider.

### Record a guided flow

1. On Android 14 or later, open a flow and choose **Record with assistance**. Enable Accessibility when prompted.
2. Enter “Open YouTube and go to Shorts” and choose **Ask assistant**. Confirm the app and the proposed launch. The recorder sets Start and inspects the visible screen.
3. Check that the highlight is on the Shorts tab. Choose **UI element · preview** or **Image · Visual Trigger**. For an image, allow screen capture and review the crop and search area.
4. Choose **Save only** to keep the step without performing it, or choose the action that saves and tries it. If the highlight is wrong, reject it and rescan or select the target manually.
5. Choose **Save and review flow** to save immediately, or **Finish · review graph** to edit the draft before saving. **Run** replays the saved steps locally. Use **Stop** to end a run.

### Handle a missing image

For “Play one piece video in YouTube”, review the search text before approving it. If the assistant picks the wrong field, reject it and choose the field manually. At the results, choose a thumbnail with **Image Match**. Review the crop, search area and time allowed for the image to appear.

After saving the target, choose **Add condition**. For example, enter “on image not found, open Notes”, confirm the installed app and review the **Missing** connection. If capture is blocked or several identical images match, the run stops for review. Neither case opens Notes.

| When the image is missing | What happens |
| --- | --- |
| “Wait 2 seconds” | The flow waits once and continues along that path. |
| “Wait 2 seconds and retry” | The flow waits and checks the image one more time. |
| “Retry 3 times” | The flow makes up to three more checks after the initial search. |
| “Swipe down every 3 seconds” | The assistant asks how many times to retry. Enter a count or choose **Retry until found or stopped**, then review and save. The interval includes the swipe and image check. |
| **Retry until found or stopped** | The flow keeps checking while the image is missing. Use **Stop** to end the loop. |

After a swipe, the flow checks fresh frames before tapping the image at its latest stable position. A slow screen can extend the interval. If the image keeps moving or matches multiple locations, the flow stops without tapping.

[Android app guide](../app/src/main/assets/knowledge/android_app_guide.md#semantic-automation)

## Pair a Windows PC

1. Install and open the Desktop Agent on your PC. Connect it and the Android device to the same local network. [Desktop Agent releases](https://github.com/Autonion/Autonion-Agent/releases)
2. Open **Cross-Device Sync → Devices** on the phone and switch on **Cross-Device Automation**. Select the discovered PC and enter the six-digit PIN displayed by the Agent.
3. When the PC shows **Connected**, open **Flows** to see flows saved on the PC, or use **Ask** to send a desktop command. Two-way text clipboard sync has its own switch under **Devices**.
4. For browser page controls, use the extension for the device running the browser. [Desktop browser extension](https://github.com/Autonion/Autonion-Extension) · [Android browser extension](https://github.com/Autonion/Autonion-Android-Extension)

If **Service Connected** appears, the phone has reached the pre-login helper. Configured unlock flows are available there. Open the full Agent on Windows to use **Rules** or **Ask**. [Desktop Agent guide](../app/src/main/assets/knowledge/desktop_agent_guide.md)

## Build from source

| Requirement | Project configuration |
| --- | --- |
| Git and Git LFS | The OpenCV SDK and the MiniLM ONNX asset are stored in LFS. |
| Android Studio and Java | Use a Studio version compatible with the repository’s Android Gradle Plugin. Java source/target is 17. CI starts the wrapper with JDK 17, and the checked-in Gradle daemon criteria request JetBrains JDK 21. Allow Gradle to provision that runtime or provide it locally. |
| Android SDK | Install Platform 37 to compile. The app targets API 36 and runs on API 24+. Install platform-tools to deploy to a device. |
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
