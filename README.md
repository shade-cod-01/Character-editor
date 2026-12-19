# Character Vault — Android starter

Offline-first Android starter for character writing and HTML/CSS/JavaScript experiments.

## Included
- Kotlin + Jetpack Compose Android app.
- Separate Character Prompt, Dialogue Examples, Scene Title, Scene Prompt and Initial Message fields.
- Save the current character draft locally on the device.
- Web Studio with HTML, CSS and JavaScript editors plus an in-app WebView preview.
- GitHub Actions workflow that builds a debug APK artifact.

## Build locally
Requirements: Android Studio, JDK 17, Android SDK 35, Gradle 8.9.
1. Open this folder in Android Studio.
2. Let Gradle sync complete.
3. Choose **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

Or run `gradle assembleDebug`. The APK appears at `app/build/outputs/apk/debug/app-debug.apk`.

## Build on GitHub
Upload/push these files to the `main` or `master` branch. Open the repository's **Actions** tab and run **Android CI**. Download the `CharacterVault-debug` artifact when the workflow completes.

## What's not included yet
This is the first foundation, not the complete advanced editor. It currently saves one character draft. Multiple-character management, separate `.txt` export/import, project folders, ZIP backup/restore, image gallery, syntax highlighting, richer code editing and version history are next-stage features.

The preview executes the JavaScript written in the Web Studio. It has no native JavaScript bridge and local file/content access is disabled. Only preview code you trust.

## License
GPL-3.0, aligned with the target repository's license. Preserve license notices when redistributing.
