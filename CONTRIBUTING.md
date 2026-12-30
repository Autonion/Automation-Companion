# Contributing to Autonion

Thanks for helping improve Automation Companion for Android. Bug reports, documentation fixes, tests and code changes are all welcome.

> [!IMPORTANT]
> Report suspected vulnerabilities and data leaks [privately](SECURITY.md). Keep details out of public issues and pull requests.

## Report a bug or suggest a feature

Search [existing issues](https://github.com/Autonion/Automation-Companion/issues) first. If someone has reported the same problem, add any new details there.

- **[Report a bug](https://github.com/Autonion/Automation-Companion/issues/new?template=bug_report.md)** with the shortest steps that reproduce it, the expected and actual results, your device model, Android version and app version. For a sync issue, include the Desktop Agent version too.
- **[Request a feature](https://github.com/Autonion/Automation-Companion/issues/new?template=feature_request.md)** by describing the task you want to automate and how you would check that it works. For a large change, discuss the approach before starting implementation.

Use sample data in screenshots, recordings and logs. Remove personal messages, phone numbers, location details, API keys and pairing codes. Avoid uploading full backups or flow exports, which can include screen images and text.

## Set up a development build

1. Fork the repository and install [Git LFS](https://git-lfs.com/) for the OpenCV files and MiniLM model. Replace `YOUR-USERNAME` with your GitHub username and choose a descriptive branch name.

   ```sh
   git lfs install
   git clone https://github.com/YOUR-USERNAME/Automation-Companion.git
   cd Automation-Companion
   git lfs pull
   git switch -c fix/reminder-time master
   ```

2. Open the project root in Android Studio. Install Android SDK Platform 37, NDK (Side by side) and CMake 3.22.1. CI starts Gradle with JDK 17. The Gradle daemon uses JetBrains JDK 21, which Gradle can provision. See [Build from source](docs/getting-started.md#build-from-source) for SDK and toolchain setup.
3. From the repository root, build the debug APK and run the JVM tests with the checked-in Gradle wrapper.

   **Windows PowerShell**

   ```powershell
   .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
   ```

   **macOS or Linux**

   ```sh
   sh gradlew :app:assembleDebug :app:testDebugUnitTest
   ```

## Make and verify your change

The Android app lives in a single `:app` module. Use the [project overview](docs/PROJECT_OVERVIEW.md) to find the relevant feature, shared services and storage code. Follow the surrounding Kotlin and Compose conventions and keep unrelated cleanup separate.

- Add a regression test for a bug fix when practical. Put JVM tests in [app/src/test](app/src/test) and device tests in [app/src/androidTest](app/src/androidTest).
- For UI, permission or automation changes, try the affected workflow on a test device or emulator. Check what happens when the user cancels, denies access or stops a running flow. Keep Android 7.0 (API 24) compatibility in mind.
- For changes to saved flows, backups or database schemas, check that older data still loads. For pairing or desktop commands, run the [cross-device regression checks](tools/cross_device_regression/README.md).
- Run `:app:lint` with the same wrapper. Use `:app:connectedDebugAndroidTest` for device tests. See [Tests and CI](docs/getting-started.md#tests-and-ci) for release checks and the full workflow.

## Open a pull request

Target `master` and fill in the [pull request template](.github/PULL_REQUEST_TEMPLATE.md).

- Explain the change, link any related issue and give reviewers steps to verify the result.
- List the checks you ran, the Android versions you tested and anything you could not verify. For documentation-only changes, check links and examples.
- Update the [feature guide](docs/features.md) for user-facing changes. Flag any changes to permissions, stored data or information sent off the device.
- Review the diff for credentials, signing keys, `local.properties` and generated build output.

Address review feedback and get a reviewer's approval before merging. The project uses the [PolyForm Noncommercial License 1.0.0](LICENSE).
