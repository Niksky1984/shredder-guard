# 🛡️ Shredder Guard: how to get it onto his phone

Shredder Guard is a small Android app. While one of his session windows is open and that session is not done,
it shows your alert video full screen over any app (games too), every N minutes (Dad's desk → Rules → 🚨 Strict alerts).
It goes quiet while a session runs and for the rest of the day once the session counts.

## 1. Build the app on GitHub (once, about 5 minutes, free)
1. github.com → **New repository** → name `shredder-guard` → Private → **Create repository**.
2. On the new repo page click **uploading an existing file**. Unzip `ShredderGuard_source.zip` on your PC and drag
   **everything inside the folder** onto the page (including the `.github` folder) → **Commit changes**.
3. Check that the file `.github/workflows/build.yml` is in the repo. If it is missing: **Add file → Create new file**,
   name it `.github/workflows/build.yml`, paste the content of that file from the zip, **Commit**.
4. Open the **Actions** tab. "Build Shredder Guard" runs by itself (3–6 minutes). When it shows a green ✓, click it →
   at the bottom under **Artifacts** download **ShredderGuard-apk** (a zip with `ShredderGuard.apk` inside).
   A red ✗: open it, copy the error lines and send them to Claude.

## 2. Install on his phone
1. Send `ShredderGuard.apk` to his phone (Telegram to yourself, Google Drive or USB) and open it.
2. Android asks to allow installing from that app → allow → **Install**.
   (Do this before you switch on Family Link supervision, which can block installing apps from outside Google Play.)

## 3. Set it up (on his phone, takes 2 minutes)
1. Dad's desk → **Setup → 4 · Shredder Guard**: type your PIN → **Make the Guard code** → **Copy the code** → send it to his phone.
2. Open Shredder Guard → paste the code → **Save**. Then delete the message with the code.
3. Press the 4 buttons until they are green ✅:
   - Display over other apps · Notifications · Battery: no restrictions · Xiaomi/Redmi: Autostart ON
   - Redmi also: Settings → Apps → Shredder Guard → Battery saver → **No restrictions**; and in the recent-apps screen, lock the Guard card (padlock).
4. **🧪 Test the alert now**.

## 4. Turn it on
- Studio → Media → **🚨 English-time alert** → your 9:16 MP4 → **Publish**.
- Dad's desk → Rules → **🚨 Strict alerts** → on, every 7 min → **Save**.

## Good to know
- Changing or removing Guard's setup on his phone needs your PIN.
- He can still force-stop or uninstall it in Android's settings. You will see it: Dad's desk → Overview → 🛡️ Guard turns
  orange ("silent for … min" or "Display over other apps is switched off"). Use Family Link to block what you can.
- No internet: Guard keeps alerting with the last rules it saw (switching off Wi-Fi does not stop it).
- Guard reads the same files as Dad's desk (your private repo) with his phone's token. It reports every 15 minutes.
