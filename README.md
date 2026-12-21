# 🛡️ Shredder Guard 2.2: how to get it onto his phone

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
3. Press the 5 buttons until they are green ✅:
   - Display over other apps · Notifications · Battery: no restrictions · Xiaomi/Redmi: Autostart ON
   - **Usage access** → Shredder Guard → allow (needed for the 🧊 Yeti video on blocked apps and for phone usage in the parent remote)
   - Redmi also: Settings → Apps → Shredder Guard → Battery saver → **No restrictions**; and in the recent-apps screen, lock the Guard card (padlock).
4. **🧪 Test the alert now**, **🧪 Test: blocked app (Yeti)**, **🧪 Test: no cheating**.

## Updating Guard later
**Since 2.8 Guard updates itself** (within about an hour of a green build). 2.9 shows why phone usage fails; 2.9.1 fixes the crash (Android 16 events without an app name); **3.0** adds the weekly sleep schedule (each day its own bedtime / wake-up).
All versions from 2.0 on are signed with the same key, so a new APK installs over the old one (keeps the setup).
With phone control on: first switch off "No apps from outside Google Play" in Dad's desk → 📱 Phone, install, switch it on again.

## 4. Turn it on
- Studio → Media → **🚨 English-time alert** → your 9:16 MP4 → **Publish**.
- Dad's desk → Rules → **🚨 Strict alerts** → on, every 7 min → **Save**.

## Good to know
- Changing or removing Guard's setup on his phone needs your PIN.
- He can still force-stop or uninstall it in Android's settings. You will see it: Dad's desk → Overview → 🛡️ Guard turns
  orange ("silent for … min" or "Display over other apps is switched off"). Use Family Link to block what you can.
- No internet: Guard keeps alerting with the last rules it saw (switching off Wi-Fi does not stop it).
- Guard reads the same files as Dad's desk (your private repo) with his phone's token. It reports every 15 minutes.

## 5. 📱 Phone control (Guard 2.0, one time, about 20 minutes, PC + USB cable)
With phone control, Guard becomes the phone's **Device Owner** (the mode companies use for work phones):
it can pause apps (Dad's desk → 📱 Phone), and he can't uninstall Guard or Word Shredder, force-stop them, factory reset,
use safe mode, install apps from outside Google Play or change the date and time (each protection can be switched in Dad's desk).

### A. Update Guard to 2.0 (first time only)
Guard 2.0 has its own fixed signing key, so the first time **uninstall the old Guard** (Settings → Apps → Shredder Guard → Uninstall),
then install the new `ShredderGuard.apk`, paste the Guard code again and turn the 4 buttons green.
(Later updates install over it. With phone control on, first switch off "No apps from outside Google Play" in Dad's desk → 📱 Phone.)

### B. On his phone
1. Settings → About phone → tap **OS version** 7 times → "You are now a developer".
2. Settings → Additional settings → **Developer options**: switch on **USB debugging**, **Install via USB** and
   **USB debugging (Security settings)** (Xiaomi asks for a Mi account and a SIM card for this one).
3. **Remove every account for a moment**: Settings → Accounts & sync → Google, Xiaomi (Mi account), WhatsApp, Telegram, … → remove / sign out.
   Photos, contacts and chats stay in the cloud; you add the accounts back in step D.
4. Settings → Apps → **Dual apps**: switch all off. **Second space**: delete it if there is one.

### C. On your PC
1. Unzip this folder and double-click **setup_phone_control.bat**.
2. Connect his phone with the USB cable, unlock it, press **Allow** on "Allow USB debugging?".
3. The window shows the accounts (must be empty) and then the result. **"Success: Device owner set"** = done.

### D. Back on his phone
1. Add his accounts again (Google first, then Xiaomi, WhatsApp, …).
2. Open Shredder Guard: it shows **📱 Phone control: ON**.
3. Dad's desk → **📱 Phone**: choose the mode, night lock, which apps are ✅ / ⏱ / ⛔, and the protections. Press Save.
   Leave "No USB debugging" OFF until everything works.

### Good to know
- To switch everything off: Shredder Guard on his phone → 🔒 Dad (PIN) → **Release phone control**.
- Chrome stays allowed (Word Shredder runs in it), so websites like YouTube in Chrome still open. Block that with Google Family Link if needed.
- A wipe from the phone's recovery menu (hardware buttons) can't be blocked by any app. After it, the phone asks for his Google account password, and Dad's desk shows Guard as silent.

## New in 3.7 · 🗂 whole sessions
- With Dad's 🗂 session plan on (Word Shredder 2.16), a session counts only when the words drill **and** its tasks (verbs, reading, speaking, logic) are done in its time window. Word Shredder logs a `slot` marker then; Guard's alerts, "English first" lock and ⏰ last-chance warning wait for that marker instead of the words drill alone.

## New in 3.6 · ▶ straight to the session
- The ⏰ last-chance pop-up has a **▶ Do my session now** button that opens Word Shredder.

## New in 3.5 · ⏰ Last-chance warning on time
- When penalties for missed sessions are on, Guard itself shows "⏰ Last chance: 16:30–17:30 session" N minutes before an open session closes (Dad's desk → ⛔ Penalties → Last-chance warning). Before, the penalty robot sent it, but GitHub runs the robot only every few hours, so it was usually too late.
- Once per slot per day; not when the session is done or running, the day is excused, or the robot already warned. The robot stops warning while Guard 3.5+ reports.

## New in 3.4 · ❓ what opens the phone · safer updates

- The lock / sleep / punishment window shows one line under the title: what opens the phone again ("Do your English session…", "It opens by itself in the morning", "Only Mom or Dad can open it").
- Shorter punishments: when Mom or Dad approve ⚡ earned time off in the remote, the clock just follows the new time.
- **Safer updates:** only builds of `main` install on his phone (other branches build and test only). To roll back, run the *Build Shredder Guard* workflow by hand with a commit id: it rebuilds that commit with a higher version number so his phone installs it.
- **Parity test:** every build checks Guard's punishment maths against Word Shredder's (`tools/parity-cases.json` there); a difference stops the build.
- **Watchdog** (`.github/workflows/watchdog.yml`, every 30 min): alerts Mom and Dad (ntfy, the remote's 🔔 settings) when Guard is silent 40+ min, lacks a permission, or an update hasn't installed in 3 h; "✅ fine again" when it clears.

## New in 3.3 · 🎲 Random punishments
- A punishment Mom / Dad put on **random activation** (Word Shredder 2.5) starts by itself at its secret time: Guard locks the phone, shows the ⛔ punishment window (if it is on) and the live clock, exactly like an activated one. One at a time, after a running punishment.

## New in 3.2 · ⏱ Live punishment clock
- The ⛔ punishment window plays the punishment video once, then shows the **live punishment clock** (the same as in Word Shredder 2.4 and the remotes): a 60-minute timer, red = time left, ticking second hand, **PUNISHMENT TIME: h:mm:ss** on the sign.
- When the time is up (or Mom / Dad ends the punishment) the ice cracks and Mom's / Dad's **🔓 punishment: unlocked** video plays, then the window goes. If the clock wasn't on screen, a short window does this (only when the punishment window is on and the screen is on).
- The frame comes from Studio → Media → ⏱ Punishment clock, else the built-in one. Guard now also downloads the two "punishment: unlocked" videos.

## New in 3.1 · 🪟 Pop-up settings
- Every window Guard shows (🌙 night, ☀️ morning, 🔒 lock, ⛔ punishment, 🚨 alert, 🧊 Yeti, 🚫 cheat, 💬 messages) follows Dad's desk → 📱 Phone → 🪟 Pop-ups: how long it stays (video / set time / the whole night or lock / until closed), how it closes (no / OK after N s / PIN), whether it comes back (each time the screen turns on, every N min), loop and sound.
- New: a **🔒 lock window** while the phone is locked and a **⛔ punishment window** while a punishment runs (videos: Studio → Media → 🔒 LOCK ON, and the punishment's own video). Both are off until you switch them on.
- Long windows have a **📞 Phone** button (away for 2 min) and step aside for calls and the alarm clock; they let the screen go dark (battery). A message from Mom / Dad comes before them; they come back after it.
- Updates itself like 2.8+. Nothing to set up again.

## New in 2.8 · 🔄 Guard updates itself · ⛔ punishments · 📚 5 years of usage
- **🔄 Self-update (one-time setup, 5 min):**
  1. Make a token: https://github.com/settings/personal-access-tokens/new → name "Guard self-update" → Only select repositories: **wordshredder-data** → Contents: **Read and write** → Generate → copy.
  2. Open https://github.com/Niksky1984/shredder-guard/settings/secrets/actions → **New repository secret** → Name `DATA_TOKEN` → paste → Add secret.
  3. From now on: upload the new Guard source (upload_guard.bat) → the build puts the APK into wordshredder-data/guard/ → within about an hour Guard on his phone installs it by itself (only with phone control ON). Nothing to tap on his phone, no protection to switch off.
- **⛔ Punishments**: a running punishment locks the phone before anything else (free time doesn't beat it); its minutes pause during sleep time. Lock screen text: "Mom's punishment: Argued with Mom".
- **📚 History**: every finished day goes into log/usage-YYYY.json (one file per year), for the 5-year graphs in the remotes.
- **Uploading the source needs one more permission once**: the upload token must also have **Workflows: Read and write** for the shredder-guard repo (the build file changed). Edit the token at https://github.com/settings/personal-access-tokens.

## New in 2.7
- **⏱ Timed locks**: "Lock for 2 h 12 min" / "Lock until 21:30" from the remote or Dad's desk; the apps open again by themselves when the time is up.
- **🔓 Unlock pop-ups** and the lock / unlock messages with your animation.
- **📊 Usage in detail** every 10 min: minutes per hour, screen unlocks, first / last use, use during sleep time, how often each app was opened, app type (game, video, chat…), and the app he is using right now.
- **🖼️ Screen border** (Studio → Media): laid over the 9:16 clips and messages. Needs a picture with a see-through middle (PNG / WebP / animated WebP).
- Update as before: switch off "No apps from outside Google Play" in Dad's desk → Save → install the APK over the old one → switch it on again.

## New in 2.6.1
- Fix: after updating to 2.6 the Guard icon could stay hidden (Xiaomi does not restart Guard after an update). The icon is now always there after installing or updating, until you switch on "Hide Shredder Guard".

## New in 2.6 · 🌙 Sleep time
- Dad's desk → 📱 Phone → **🌙 Sleep time** (e.g. 23:10 – 06:10) → Save. **The whole phone sleeps** (on by default): every app is paused, only calls and the alarm clock work.
- When sleep time starts, **goodnight.mp4** plays once full screen, closes by itself, and the phone sleeps. When it ends, **Goodmorning.mp4** plays once the first time he switches the screen on. If the screen is off at 23:10, the good-night video plays when he next switches it on.
- Free time from Mom / Dad at night (⏰ Ask for time) works as usual; good night plays when it runs out.
- Videos: Studio → Media → 🌙 Good night / ☀️ Good morning → Publish. Guard downloads them within 30 min.

## New in 2.5 · 🙈 Hidden + can't be deleted
- **Hide the icon**: Dad's desk → 📱 Phone → Protections → **🙈 Hide Shredder Guard** → Save. Within ~2 min the icon disappears; Guard keeps running.
- **Open it while hidden**: in the Phone app dial **\*#\*#48273#\*#\*** (G-U-A-R-D). Guard's menu still asks for your PIN. If the dialer on his phone ignores the code, switch the setting off in Dad's desk and the icon comes back within ~2 min.
- **Its notification** is now "minimum" priority: no icon in the status bar, folded at the bottom of the notification list (Android always keeps one for a running guard; it can't be removed completely).
- **Can't be deleted** (already since 2.0, with phone control ON): Guard and the installed Word Shredder app can't be uninstalled, force-stopped, disabled or have their data cleared. "Release phone control" in Guard's PIN menu undoes it and brings the icon back.

## New in 2.4
- **💬 Messages from Mom and Dad** pop up full screen over any app: their GIF / MP4 from the Studio animation set, the title and their text, OK after 3 seconds. They arrive within about 2 minutes.
- When Mom locks the phone, the lock screen says "Mom locked the phone".
- Update: Actions → build → install the APK over the old one. Nothing to set up again.

## New in 2.3
- Sends **🔔 alerts** through ntfy (a missed session, a trick caught) when alerts are on in Dad's desk → Setup → 6. Update the same way as before (Actions → download the APK → install over the old one; nothing to set up again).

## New in 2.2
- 🎮 Counts the minutes he spends in apps that follow the rules, for **Earn game time** (Dad's desk → 📱 Phone). When his earned time is used up, those apps pause until he does more English.
