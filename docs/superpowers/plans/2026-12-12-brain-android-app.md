# Brain Android App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A downloadable Brain APK that opens the user's brain web app full screen and adds Share to Brain for
text, links and photos.

**Architecture:** A small Kotlin app (`android/`) shows the existing web app in a WebView.
- **Brain address:** typed on the phone at first run.
- **Sharing:** shared items are held by the app and *pulled* by the web app through a JavaScript
  interface (`BrainAndroid.takeShare()` returns JSON).
  - Text and links open the existing Quick capture.
  - Photos go to the existing `POST /api/share` with `file: {name, data}` (that endpoint already saves a
    picture into an inbox note).
- **Project layout:** pure logic lives in a plain Kotlin/JVM module (`android/core`) whose tests run
  anywhere. The Android module (`android/app`) is built only where the Android SDK exists: GitHub Actions.
- **Releases:** GitHub Actions publishes `Brain.apk` to a `brain-android` release.

**Tech Stack:** Kotlin 2.0.21, Android Gradle Plugin 8.7.3, Gradle 8.14 wrapper, JUnit 4, AndroidX
WebKit/AppCompat, GitHub Actions (`actions/setup-java`, `gradle/actions/setup-gradle`), `gh release`.

**Spec:** `docs/superpowers/specs/2026-12-12-brain-android-app-design.md`

## Global Constraints

- The repo is public. No brain address, IP, hostname or token in code, tests, the APK or the workflow.
  The address is typed on the phone and stored in the app's private SharedPreferences.
- Package `dev.brain.app`, app name "Brain", minSdk 26, compileSdk/targetSdk 35. The icon is the
  existing `brain/web/icon-512.png`.
- Every APK is signed with one release key from the secrets `ANDROID_KEYSTORE_B64`,
  `ANDROID_KEYSTORE_PASS` (key alias `brain`). If they're missing, the build makes a debug-signed APK
  and the workflow prints a warning.
- Only the brain's own origin loads inside the app. Any other http(s) link opens in the phone's browser.
- Photos are shrunk to at most 1600 px on the long side, JPEG quality 85, with at most 10 per share.
  Above 10, the first 10 are sent and the toast says "Only the first 10 pictures were saved".
- Version: `versionName = "<brain VERSION>.<run number>"`, `versionCode = <run number>`.
- Tests:
  - JVM: `cd android && gradle :core:test` (works here and in CI).
  - Brain: `cd brain && python3 -m pytest -q tests`.
  - The full APK build runs only in CI.

## Review Focus

1. **Brain address typed sloppily** (`codex…:8443` without `https://`, with a trailing path or spaces,
   or `ftp://`/garbage). It's normalized to `https://host:port/`, or rejected with "That doesn't look like
   a web address".
2. **Share while not logged in, or while the brain is still loading.** The share waits and is applied
   once the web app has started (after login). It's never lost and never applied twice.
3. **Shared text with quotes, newlines, emoji, `</script>`, or a 5 MB text.** The JSON stays valid and
   text is cut to 100,000 characters.
4. **Brain unreachable at launch** (Tailscale off). The app shows "Can't reach your brain" with **Try
   again** and **Change address**, not a blank WebView.
5. **Many or huge photos** (10+, or 50 MP). They're shrunk and capped as above, with no
   out-of-memory crash (decode with `inSampleSize`).

---

### Task 1: Web app takes shares from the Android app

**Files:**
- Modify: `brain/web/index.html` (the `start()` function and a new `brainShare` function next to it)
- Test: `brain/tests/test_brain.py` (new test `test_web_app_takes_android_shares`)

**Interfaces:**
- Produces:
  - **`async function takeAndroidShare()`** in the web app:
    - If `window.BrainAndroid?.takeShare` exists, it calls it.
    - It parses the JSON `{title, text, url, files: [{name, data}]}`, or returns if the string is empty.
  - **Files:** each file is POSTed as `api("POST", "share", {title, text: i === 0 ? text : "", url: "", file:
    {name, data}})`, then the toast `Saved N picture(s) to your inbox`. If `files.length > 10`, the
    toast adds `(only the first 10)`.
  - **No files:** it calls the existing `capture("link", {url, text, title})`.
  - **When it runs:**
    - it's called at the end of a successful `start()`;
    - and on `window.addEventListener("brainshare", …)`, but only when `S.info` is set. Otherwise
      `start()` picks it up after login.
  - Android contract (Task 3): `BrainAndroid.takeShare(): String` returns the pending share once, then
    "", and the app dispatches `window.dispatchEvent(new Event("brainshare"))` when a new share
    arrives.

- [ ] **Step 1: Write the failing test.** `test_web_app_takes_android_shares` (with the TestServer used
  by the other web tests) GETs `/` and asserts the HTML contains:
  - `BrainAndroid.takeShare`;
  - `"brainshare"`;
  - `api("POST", "share"` inside `takeAndroidShare`.

  Using the existing API, it also POSTs `/api/share` with `{"title": "", "text": "caption", "file":
  {"name": "p.jpg", "data": <a 1×1 JPEG data URL>}}`. It asserts that the returned note path starts
  with `inbox/` and that the note contains `![[` and `caption`. This pins the endpoint the app relies on.
- [ ] **Step 2: Run** `cd brain && python3 -m pytest -q tests -k android_shares`. Expected: FAIL on the
  first HTML assertion.
- [ ] **Step 3: Implement** `takeAndroidShare` and the two call sites in `brain/web/index.html`.
- [ ] **Step 4: Run** the full brain suite. Expected: all pass.
- [ ] **Step 5: Commit** `"Web app: take shares from the Android app"`.

### Task 2: Android project, core logic and tests

**Files:**
- Create:
  - `android/settings.gradle.kts`: includes `:core` always, and `:app` only when `ANDROID_HOME` or
    `ANDROID_SDK_ROOT` is set or `local.properties` exists;
  - `android/build.gradle.kts`, `android/gradle.properties`;
  - the Gradle wrapper (`android/gradlew`, `gradlew.bat`, `gradle/wrapper/*`), generated with `gradle
    wrapper --gradle-version 8.14.3`;
  - `android/core/build.gradle.kts` (kotlin-jvm 2.0.21, JUnit 4.13.2, `org.json:json:20240303`);
  - `android/core/src/main/kotlin/dev/brain/core/Address.kt`, `Share.kt`;
  - `android/core/src/test/kotlin/dev/brain/core/AddressTest.kt`, `ShareTest.kt`;
  - `android/.gitignore` (build/, .gradle/, local.properties, *.jks).

**Interfaces:**
- Produces:
  - **`object Address`:**
    - `fun normalize(input: String): String?` adds `https://` when there's no scheme, keeps
      `http://`, strips the path/query/fragment and whitespace, and returns `scheme://host[:port]/`.
      It returns `null` for an empty host, a non-http(s) scheme, spaces inside the host, or a parse
      error.
    - `fun sameOrigin(base: String, url: String): Boolean`
  - **`data class SharedFile(val name: String, val data: String)`**
  - **`data class ShareBundle(val title: String, val text: String, val url: String, val files:
    List<SharedFile>)`**, with:
    - `fun toJson(): String`, using org.json;
    - text cut to 100,000 characters;
    - `files` capped at 10 with `"more": n` when there are more.
  - **`object ShareParse`:** `fun fromText(subject: String?, text: String?): ShareBundle`. If the text is
    exactly one http(s) URL, it moves it into `url`; otherwise it keeps the text as is (the brain
    already pulls links out of text).

- [ ] **Step 1: Write the failing tests.**
  - `AddressTest`:
    - `normalize("codex.example.ts.net:8443") == "https://codex.example.ts.net:8443/"`
    - `normalize(" https://a.b:8443/notes?x=1 ") == "https://a.b:8443/"`
    - `normalize("http://192.0.2.1:8080") == "http://192.0.2.1:8080/"` (a documentation IP)
    - `normalize("ftp://a.b")`, `normalize("")` and `normalize("not a host")` are all `null`
    - `sameOrigin("https://a.b:8443/", "https://a.b:8443/api/x")` is true
    - `sameOrigin` is false for `https://a.b/` (a different port) and for `https://evil.com/`
  - `ShareTest`:
    - `fromText("Look", "https://x.y/z").url == "https://x.y/z"`, and its text is empty;
    - text with `"quotes" \n </script> 😀` round-trips through `JSONObject(toJson())` unchanged;
    - a 5,000,000-character text becomes 100,000;
    - 12 files give 10 in the JSON and `more == 2`.
- [ ] **Step 2: Run** `cd android && ./gradlew :core:test`. Expected: FAIL (unresolved `Address`).
- [ ] **Step 3: Implement** `Address.kt` and `Share.kt`. `normalize` uses `java.net.URI`.
- [ ] **Step 4: Run** it again. Expected: BUILD SUCCESSFUL, with all tests passing.
- [ ] **Step 5: Commit** `"Android: project and core logic (address, share bundle)"`.

### Task 3: The Android app

**Files:**
- Create:
  - `android/app/build.gradle.kts` (AGP 8.7.3, namespace `dev.brain.app`; signing from env
    `ANDROID_KEYSTORE_FILE`/`ANDROID_KEYSTORE_PASS`, falling back to debug);
  - `android/app/src/main/AndroidManifest.xml`;
  - `android/app/src/main/kotlin/dev/brain/app/MainActivity.kt`, `SetupActivity.kt`, `Images.kt`;
  - `android/app/src/main/res/` (mipmap icons generated from `brain/web/icon-512.png`,
    `values/strings.xml`, `values/themes.xml`, `xml/shortcuts.xml`).

**Interfaces:**
- Consumes: `Address`, `ShareBundle`, `ShareParse`, `SharedFile` (Task 2), and the `takeShare` /
  `brainshare` contract (Task 1).
- Produces:
  - **The manifest:**
    - permissions `INTERNET` and `RECORD_AUDIO`;
    - `MainActivity` has `launchMode="singleTask"` and intent filters for `SEND` (`text/*`, `image/*`)
      and `SEND_MULTIPLE` (`image/*`);
    - a static shortcut "Change brain address" opens `SetupActivity`;
    - `android:usesCleartextTraffic="true"`, because a LAN brain may be http.
  - **`SetupActivity`:**
    - one text field and a Save button;
    - an invalid address shows "That doesn't look like a web address";
    - it saves `Address.normalize(...)` to SharedPreferences `brain`, key `url`, then opens
      `MainActivity`.
  - **`MainActivity`:**
    - **Start-up:** with no saved URL it opens `SetupActivity`; otherwise the WebView (JavaScript,
      DOM storage, media playback without a gesture) loads the URL.
    - **Links:** `shouldOverrideUrlLoading` keeps same-origin URLs and sends others to `ACTION_VIEW`.
    - **Microphone:** `onPermissionRequest` grants `RESOURCE_AUDIO_CAPTURE` after the runtime
      `RECORD_AUDIO` permission.
    - **Files:** `onShowFileChooser` uses `registerForActivityResult(GetMultipleContents)`.
    - **Downloads:** they go to `DownloadManager`.
    - **Brain unreachable:** `onReceivedError` for the main frame shows a native view: "Can't reach your
      brain", with **Try again** (reload) and **Change address**.
    - **Back button:** it goes back in the WebView's history.
    - **Shares:** `@JavascriptInterface takeShare(): String` returns and clears the pending share JSON.
      `handleShare(intent)`, called from `onCreate` and `onNewIntent`, builds the `ShareBundle` (images
      through `Images.toDataUrl`) on a background thread. It stores the JSON, then runs
      `evaluateJavascript("window.dispatchEvent(new Event('brainshare'))")` on the UI thread.
  - **`Images.toDataUrl(context, uri): SharedFile?`** decodes the bounds first, picks an `inSampleSize`
    so the long side is at most 3200, scales to 1600, compresses to JPEG 85, and returns
    `data:image/jpeg;base64,…`. The file is named from the display name, with a `.jpg` extension.

- [ ] **Step 1: Write** the files above. There's no local test: the Android SDK isn't available in this
  environment, so Task 4's CI build is this task's test.
- [ ] **Step 2: Verify** `cd android && ./gradlew :core:test` still passes. Settings must skip `:app`
  here, with no SDK.
- [ ] **Step 3: Commit** `"Android: the Brain app (WebView, setup, Share to Brain)"`.

### Task 4: Build in GitHub Actions and publish the APK

**Files:**
- Create:
  - `.github/workflows/android.yml`;
  - `android/README.md` (install, update and change-address instructions for the phone).
- Modify: `brain/README.md`, adding a short "Android app" section that links to `android/README.md`.

**Interfaces:**
- Consumes: the Gradle project (Tasks 2–3).
- Produces: a workflow that runs on pushes to `main` and to `ccr-*` branches when anything under
  `android/**` or `brain/web/**` changes, and also on `workflow_dispatch`. Its steps:
  1. checkout;
  2. setup-java (temurin 17);
  3. setup-gradle;
  4. if `ANDROID_KEYSTORE_B64` is set, decode it to `$RUNNER_TEMP/brain.jks` and export
     `ANDROID_KEYSTORE_FILE`/`ANDROID_KEYSTORE_PASS`; otherwise print `::warning::No signing key:
     debug-signed APK (updates will need an uninstall)`;
  5. `./gradlew :core:test :app:assembleRelease`, with `-PbrainVersion=<VERSION from brain/brain.py>`
     and `-PbuildNumber=$GITHUB_RUN_NUMBER`;
  6. copy the APK to `Brain.apk`, then `actions/upload-artifact`;
  7. **only on `main`:** `gh release create brain-android --title "Brain for Android" --notes …` if it's
     missing, then `gh release upload brain-android Brain.apk --clobber`. This needs `permissions:
     contents: write`.

- [ ] **Step 1: Write** the workflow and the docs.
- [ ] **Step 2: Push** the branch and watch the run with `gh api repos/dragonx123/dbfr/actions/runs?branch=<branch>`.
  Expected: the run concludes `success` and its artifact `Brain.apk` exists. If the build fails, fix
  Task 3's code from the log and push again. Only real fixes count: never skip a step to get green.
- [ ] **Step 3: Download** the artifact (`gh api …/artifacts/<id>/zip`) and check it with
  `unzip -l` (it contains `classes.dex` and `AndroidManifest.xml`). Also check that `aapt`-free
  `unzip -p … AndroidManifest.xml` is binary XML, which shows it's a real APK.
- [ ] **Step 4: Commit** `"Android: build and publish the APK from GitHub Actions"`.

### Task 5: Release signing key (with the user's OK)

**Files:** none in the repo.

- [ ] **Step 1: Ask the user** before creating secrets in their repo. Once they say yes, generate
  `brain.jks` with `keytool -genkeypair -alias brain -keyalg RSA -keysize 4096 -validity 36500` and a
  random 32-character password in the scratchpad.
- [ ] **Step 2: Set** the `ANDROID_KEYSTORE_B64` and `ANDROID_KEYSTORE_PASS` repository secrets with
  `gh api` (sealed with the repo's Actions public key via PyNaCl).
- [ ] **Step 3: Re-run** the workflow. Expected: success, with no "No signing key" warning in the log.
- [ ] **Step 4: Send** the user the keystore and password as a backup file, saying it is the only
  copy. Then delete them from the scratchpad.
