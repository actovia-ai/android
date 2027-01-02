# Actovia Android

Native companion to [Actovia desktop](https://github.com/actovia-ai/actovia), built with Kotlin, Jetpack Compose and Material 3 for Android 11 and later. The desktop runs models and tools and owns the conversation history. Keep it running and reachable over your network or Tailscale.

[Download Actovia.apk](https://github.com/actovia-ai/android/releases/latest/download/Actovia.apk) · [Release notes and checksums](https://github.com/actovia-ai/android/releases/latest)

## Connect

1. Set a screen lock on the phone and unlock Actovia.
2. On the computer, open **Settings → Devices → Pair a device**.
3. Scan the QR code in the Android app or paste its one-time link. Check the computer name and address before pairing. A paired phone can unlock Actovia on the computer, use its tools and approve requests.
4. Open the sidebar to search, browse favorites and recent chats, or switch to Philharmonic. Tap the yellow compose button to start a chat or group. Tap the computer name for settings. A wider window keeps the sidebar open.

Long-press a conversation to see its title and available actions. Tap the title above an open chat to refresh or manage it. Use the copy button under a completed reply to copy the Markdown without the suggested follow-ups. The retry button regenerates the latest answer.

Pairing uses the SHA-256 digest of the desktop certificate in the QR code. Each pairing has an isolated HTTPS client. Credentials are encrypted locally with a session key protected by Android Keystore. Cold launch and five minutes in the background require authentication again. Conversation text, drafts and attachments are held in memory. Switching computers, locking the app or losing the process discards local drafts and interrupts live connections. An offline unpair also needs removal in the computer’s Devices list.

## Current scope on main

- Chat has paginated history, search, favorites, rename and delete, streamed replies, Stop, Markdown, image input, reasoning effort, deep research, tool approval and answer comparison.
- Philharmonic has a group list, creation and management, paged messages, live updates, questions and round interruption.
- Settings follows the iOS groups and page order. See below for what is shared with the computer.
- English and Simplified Chinese. Phone and tablet layouts. No Google Play Services required for QR scanning.

### Chat additions after v0.1.0

- Tables scroll horizontally on narrow screens. Fenced code blocks use local syntax highlighting in light and dark modes. The copy button keeps the original text. Unsupported languages and blocks longer than 20,000 characters display as plain code.
- Tap a suggested follow-up under the latest reply to send it. A schedule suggestion asks the assistant to help schedule the task.
- Tap the step summary above an answer to inspect individual calls, inputs, results and failures. Images, weather and artifacts stay in the conversation. A questionnaire or confirmation sends a chat answer. Tool approvals still require a separate decision.
- Generated images load from the paired computer as you scroll through a chat. Tap an image to zoom in. Swipe through multiple attachments in a message. The desktop media route currently serves generated images from individual chats only.
- Tap a citation badge in a reply or interactive card to find its page in **Sources**. Adjacent citations share a badge with a count of additional pages. Copy includes numbered references for cited pages.
- Site icons in badges and source lists use Google’s favicon service. The app requests icons by hostname, omitting page paths, queries and pairing credentials. Icons are cached in memory. Unavailable icons fall back to initials in source lists and a globe in inline badges.
- Tap **Read aloud** to request audio from your computer. Its configured speech provider may receive the reply text. Tap again to stop. Switching chats or leaving the app also stops playback.
- Interactive replies support the base markup format, including sliders, metrics, charts and diagrams. The renderer also understands icons and responsive grids from newer cards. If an interactive card cannot be displayed, **Show code** reveals the markup. Stock cards open TradingView on request. Steps show text only.
- Tap **Preview** on an artifact to load the renderer from a paired desktop build. The phone runs it in a network-blocked WebView with an in-memory set of static assets. **Code** opens the JSX source, including when a desktop build lacks the preview assets.

Voice input, broader file support, workforce and schedule management, health, widgets and additional translations remain open. Existing desktop versions may identify all paired native phones as iOS in the device registry.

## Settings

| Group | What you can change or inspect |
| --- | --- |
| General | Pick one of eight color tones shared with the computer. Haptic feedback stays on the phone. Opt in to reply notifications separately for each computer. |
| Computer | Switch or pair computers, rename this device, forget a connection or lock Actovia. |
| AI | Choose a provider and model, refresh the model catalog, replace or remove keys, manage built-in tools, toggle installed skills and MCP servers, and inspect server tools. Install skills and configure MCP servers on the computer. |
| Behavior | Edit personality and instructions, choose interactive UI frequency, tune conversation summarization, and create, edit, disable, restore or permanently delete stored memories. |
| Data | Review usage, streaks and top models, inspect recent backups or start a backup on the computer. Manage daily backups and restore files from the desktop. |

Changes to AI and Behavior apply to the computer's chats too. Provider and personality edits use **Save**. Before saving shared settings, the app fetches the current row and merges the edited fields into the affected columns. If you change a provider's endpoint, re-enter or explicitly remove its key. The phone never needs to retrieve the original key.

Local reply alerts contain no message text and require an active reply stream in the background. Locking Actovia or closing the app ends that stream.

Remote push requires the Actovia Firebase configuration, Google Play services, and the relay's FCM provider. Turn on notifications in Settings → Devices on the computer. The paired phone offers to enable them the next time Actovia is active. You can also use Settings → Notifications on the phone. Android 13 and later ask for system permission. The app requests an FCM token only after opt-in. Encrypted previews are decrypted with a separate Android Keystore key. Opening a notification still requires unlocking Actovia.

For the release package, place the Android client configuration for `app.yancey.actovia` in `app/google-services.json`. Tagged builds can read that JSON from the `ANDROID_GOOGLE_SERVICES_JSON` repository secret. The release configuration does not cover the `.debug` package. Builds without a matching client keep local alerts. Never put a service account key in the app or its build workflow.

## Development

Open this directory in Android Studio, or set ANDROID_HOME to an Android SDK installation with Platform 36 and Build Tools 36.0.0. The Gradle daemon uses JetBrains Runtime 21. The checked-in Gradle 9.6.0 wrapper validates the distribution checksum.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
./gradlew connectedDebugAndroidTest   # with a fresh emulator running
./gradlew assembleRelease             # unsigned, optimized with R8
```

The debug package uses a separate application ID and key. It can coexist with a release. Its APK is in `app/build/outputs/apk/debug/`. OpenSSL is needed only to prepare a signing identity. No store, developer account or signing secret is needed to build and test locally.

The interactive markup compiler and the Hugeicons catalog are bundled in `app/src/main/assets/`. To refresh both from a desktop checkout with its dependencies installed, run `scripts/refresh-compiler.sh ../actovia` with Bun. Normal builds do not require Bun or a desktop checkout.

## GitHub releases

Pull requests, pushes to main and manual runs build a debug APK, test, lint and compile the optimized app. A push of a stable version tag additionally signs and publishes a universal APK after the checks pass. See [release setup](RELEASE.md).

[Android signing](https://developer.android.com/studio/publish/app-signing) is required even for APK downloads. The project uses a self-managed key. Device, region and installer policies may affect installation of unverified apps. See [Android developer verification](https://developer.android.com/developer-verification).

The in-app Ody mark uses the light and dark 3× LaunchLogo exports from Actovia iOS. The adaptive launcher icon uses the Actovia brand layers. See [LICENSE](LICENSE).
