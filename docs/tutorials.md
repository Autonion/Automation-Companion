# Maintaining Autonion video tutorials

Starting with Android 1.2.0, you can update an existing tutorial slot without releasing another APK. **Settings → Help & feedback → Video tutorials**, feature tips, help menus and **What’s new** all read the same catalog. Earlier app builds that contain fixed URLs need an app update once.

## Announce an Agent release

After the installer is available on [GitHub Releases](https://github.com/Autonion/Autonion-Agent/releases), set the optional top-level field `agentLatest` in `tutorials-v1.json` to the latest stable version. For example, once 2.1.0 is public, use `"agentLatest": "2.1.0"` next to `"schemaVersion": 1`. Keep the existing tutorials object intact. Omit the field to withdraw the reminder. Use three numbers without a leading `v`, suffix or link.

**Cross-Device → Devices** compares this value locally with each authenticated, signed-in Agent. Dismissing a release hides its reminder until a different newer release is available. The release link is fixed in Android. Minimum compatible versions are maintained separately in the two apps. The catalog cannot lower or raise these requirements.

The earlier development build with a strict tutorial-only parser rejects unknown top-level fields and keeps its cached videos. Use the updated Android build to verify the combined file before publishing it.

## Replace a video

1. Open the [autonion-config repository](https://github.com/Autonion/autonion-config) and edit `tutorials-v1.json` at its root. Keep a link to the previous revision so you can revert it.
2. Find the slot in the table below. Copy the 11-character ID after `watch?v=` or `youtu.be/`. Leave out the URL, timestamps and other parameters.
3. Set the entry’s `videoId` and `status`. Use `current` when the controls match the app. Use `earlier` when the demonstration is still useful but the interface has changed. Leave the other entries intact.
4. Check that the JSON parses, commit the file on the branch served by GitHub Pages and wait for deployment. Check the [published catalog](https://autonion.github.io/autonion-config/tutorials-v1.json) directly. Confirm the changed key, ID and status. Test the video while signed out to catch private or unavailable uploads.
5. On the next successful refresh, open **Video tutorials** and check the corresponding feature button. Confirm they open the same video. The catalog is public. Keep secrets and private links out of it.

For example, the value of `tutorials.gesture_recording` can be this object.

```json
{
  "videoId": "9Oy_GG5JbKM",
  "status": "earlier"
}
```

## Supported slots

| JSON key | Where the user sees it |
| --- | --- |
| `gesture_recording` | Gesture Recording |
| `screen_understanding` | UI Recognition AI |
| `visual_triggers` | Visual Triggers |
| `flow_builder` | Flow Builder |
| `record_with_assistance` | Flow Builder → Record with assistance on Android 11 and later. The earlier video covers Semantic Automation. |
| `system_context` | System Context |
| `cross_device` | Cross-Device Sync |
| `hardware_remote` | Hardware Remote |
| `omni_chat` | Omni-Chat |
| `debugger` | Debugger |
| `whats_new` | General overview, also used as the fallback in What’s new |
| `whats_new_1_2_0` | Preferred overview for app version 1.2.0 |

The overview appears once. Leave `whats_new_1_2_0` set to `null` until the update video is ready. When it is ready, replace that value with a video object marked `current`. Keep `whats_new` available for other versions. The Play Store listing video is managed separately.

## Refresh and rollback

- The app reads its [bundled catalog](../app/src/main/assets/tutorials-v1.json) and last valid local copy first. It normally checks for updates on foreground entry once every 24 hours. A device without a validated connection can check again on the next foreground entry. A failed online request counts toward the daily limit. Reopening Settings does not force a download.
- The response must be HTTP 200 with `application/json`, at most 32 KiB, and contain `schemaVersion` equal to `1` and a `tutorials` object. Use only the fields shown above. IDs accept ASCII letters, digits, hyphens and underscores. The app constructs the YouTube watch URL. Redirects, invalid IDs, unknown statuses and malformed documents leave the last good list in place.
- To retire a video deliberately, set its slot to `null`. Omitting a key preserves its previous value, which can differ across installations. To restore a link, publish its previous object explicitly. If you added a value to a previously empty slot, restore the explicit `null`. Verify the public file again. Rollbacks take effect on each device’s next successful check.
- The catalog stores links only. Browsing works offline, while watching a video needs YouTube access. See the [privacy notice](../PRIVACY_POLICY.md#video-tutorials) for the network requests involved.

## Before an Android release

Review the bundled copy against the published file. Include any updated defaults you want available on a fresh offline install. Adding a new feature slot or a new version-specific key requires Android support in [TutorialCatalog](../app/src/main/java/com/autonion/automationcompanion/core/tutorials/TutorialCatalog.kt) and a label in [VideoTutorialsContent](../app/src/main/java/com/autonion/automationcompanion/features/settings/VideoTutorialsContent.kt).

Run `./gradlew :app:testDebugUnitTest --tests '*TutorialRepositoryTest'` to verify catalog validation, refresh timing, removals and rollback without editing the public file. The [Android tests](../app/src/androidTest/java/com/autonion/automationcompanion/TutorialDeviceTest.kt) also cover offline help and tutorial navigation in a separate emulator preview.
