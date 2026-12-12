# Brain for Android

Your brain's web app as an Android app, plus **Share to Brain**:
- **Links and text:** tap Share in any app → **Brain**. Quick capture opens filled in.
- **Photos:** up to 10 at a time, saved to your inbox as a note. Your brain's AI describes them, like any shared picture.

## Install (on the phone)

1. On the phone, open this repo's **Releases** page and the **Brain for Android** release, then tap **Brain.apk**.
2. Open the downloaded file. If Android asks, allow your browser to **install unknown apps**.
3. Open **Brain** and type your brain's address: the one you open it at in the browser, e.g. `https://yourname.ts.net:8443`.
4. Log in with your token, the same as in the web app.

**Updating:** download the new `Brain.apk` and open it. It installs over the old one, and your login stays.

**Change the address:** long-press the Brain icon → **Change brain address**.

**"Can't reach your brain":** turn on Tailscale (or connect to your home Wi-Fi), then tap **Try again**.

## For developers

- `cd android && ./gradlew :core:test` runs the logic tests on any machine.
- The app itself (`:app`) needs the Android SDK. GitHub Actions (`.github/workflows/android.yml`) builds it on every change and publishes `Brain.apk` from `main`.
