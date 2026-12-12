# Brain Android app (APK with Share to Brain) — design

## Intent

The user wants Brain on their Android phone as a real app they install from a downloaded APK, with
**Share to Brain**: tap Share on a link, text or photo in any app, pick Brain, and it's saved.

## What exists

- The web app is already an installable app (`brain/web/manifest.webmanifest`, `sw.js`). Its manifest
  already has a `share_target` for text and links (GET `./?title=&text=&url=`), which the web app turns
  into Quick capture. Photos can't be shared that way (GET only).
- The web app keeps its token in `localStorage`, saves links with `POST /api/share`, and uploads pictures
  with `POST /api/upload` (`uploadPicture`).

## Goals

- An APK that the user downloads from the repo's GitHub **Releases** page. It's rebuilt automatically when
  `main` changes the app, and it installs over the previous version.
- First launch asks for the brain address (the one they open in the browser). It's stored on the phone,
  never in the repo. Later launches open the web app full screen.
- Everything in the web app works inside the app: login, chat, 🎙 live mode (microphone), voice notes,
  📎 attachments (file picker), and downloads.
- **Share to Brain:**
  - text and links go through the web app's existing share flow (Quick capture, pre-filled, so the user
    can add a note and press Save);
  - **photos** (one or several) are uploaded and saved as a note in the inbox, with any shared caption
    as its text.
- Links to other sites open in the phone's browser, not inside the app.

## Non-goals

- Play Store, push notifications from the app itself (the brain's ntfy reminders stay as they are),
  widgets, offline editing beyond what the web app already does.
- A second copy of the UI: the app is the web app plus the Android parts.

## Anti-goals

- The brain address, token, or any personal detail in the repo or the APK (the repo is public).
- An update that needs uninstalling first (that would wipe the login): every APK is signed with the same
  key.
- The app opening sites other than the user's brain inside itself.

## Approaches

- **A. A small native Android app (Kotlin) with a WebView (picked).** The address is entered on the
  phone, the app has full control over sharing photos, the microphone and file pickers, and it's built
  by GitHub Actions. It's the most Android code of the three, but that's still small.
- **B. A Trusted Web Activity (Bubblewrap).** It needs the brain address baked in at build time (it
  can't be, because the repo is public) and a Digital Asset Links file on the NAS; photo sharing still
  needs extra work.
- **C. Capacitor.** It's the same WebView idea as A, but it adds an npm/Capacitor toolchain for a few
  screens of code.

The user approved wrapping the web app with Share to Brain. A is my call on the how.

## My calls

- **Minimum Android version 8 (API 26)**, target the current SDK. Package `dev.brain.app`. The app
  name is "Brain", with the existing brain icon.
- **Photos:** the app hands each shared image (shrunk to at most 1600 px, JPEG) to a small hook added to
  the web app, `window.brainShare({title, text, url, files:[{name, dataUrl}]})`. The web app uploads it
  with the same code as 📎 (`uploadPicture`) and creates the inbox note, using the token it already has.
  Text and links use the same hook, which opens Quick capture pre-filled, the same as `share_target`
  does today.
- **Signing:**
  - one release key, stored as GitHub Actions secrets (`ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASS`);
  - it's created once, with the user's OK;
  - a build without the secrets produces a debug-signed APK and says so.
- **Release:** a `brain-android` release on GitHub, replaced on each build, with `Brain.apk` attached.
  The version is the brain version plus the CI run number.
- **Changing the address later:** long-press the app icon → "Change brain address" (an app shortcut).

## Left to the builder

Gradle and Kotlin versions, the layout of the first-run screen, how the WebView permission prompts are
wired, and image shrinking details.
