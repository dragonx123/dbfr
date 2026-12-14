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

## 🌪️ Weather alerts

When you're logged in, the app keeps listening for severe weather warnings from your brain, even while it's closed (US only, from the National Weather Service).
- **Tornado warnings and emergencies** use your **alarm sound**, so they can wake you.
- **Watches and other severe warnings** use a normal alert.
- **All clears** come when a warning or watch ends.

Android shows a small "Watching for weather warnings" notification while this is on. Tap **Turn off** on it to stop; long-press the Brain icon → **Weather alerts on** to start again.

For it to work at night:
- **Allow notifications** when the app asks.
- **Allow it to run in the background** when the app asks about battery.
- Keep **Tailscale** on, so the phone can reach your brain away from home.

Your phone's own Wireless Emergency Alerts are still the fastest; keep them on too.

## For developers

- `cd android && ./gradlew :core:test` runs the logic tests on any machine.
- The app itself (`:app`) needs the Android SDK. GitHub Actions (`.github/workflows/android.yml`) builds it on every change and publishes `Brain.apk` from `main`.
