# Shredder Guard — briefing for Claude

Android app (Java, no Kotlin, minSdk 26) on the son's phone (Redmi, device owner). Enforces Word Shredder rules: pauses apps, sleep time, locks, punishments, full-screen pop-ups (videos), messages from Mom/Dad. Owner: Nikita (Niksky1984).

## ⚠️ Every push to `main` builds AND auto-installs on his son's phone
`.github/workflows/build.yml` builds every branch, but only `main` (or a manual run) uploads the APK to `wordshredder-data/guard/` (version.json); Guard installs it by itself within an hour. A build failure deploys nothing; a runtime bug DOES reach the phone. So: review carefully, keep changes small, bump the version. Test on a branch first (it builds and runs the parity test, installs nothing).
- **Rollback:** run the workflow by hand (workflow_dispatch) with input `commit`: it rebuilds that commit with versionCode = installed + 1, name `x.y-back`.
- **Parity:** the build runs `tools/Parity.java` against `wordshredder/tools/parity-cases.json` (from Word Shredder main): `Pun.current(cfg, now)` must give the pages' answers. A difference fails the build. Change punishment / sleep maths in both repos together.
- **Penalty robot:** `.github/workflows/robot.yml` (cron :17/:47) checks out wordshredder main and runs its `tools/robot.js`: after his midnight it adds the next day's penalties for missed sessions to rules.json, signed with the robot key (secret `ROBOT_KEY`, made on Dad's desk). The app needs nothing for it (punishments with `due` start by themselves). Use `[skip ci]` for changes to it.
- **GitHub cron is slow:** scheduled runs come every 3–6 h, not every 30 min. So Guard 3.5 shows the ⏰ last-chance warning itself (`Msg.warn`), and the watchdog's first step starts robot.yml (workflow_dispatch, `actions: write`) when yesterday's `penDone` is missing; its `robot` alert waits until 09:00 his time.
- **Watchdog:** `.github/workflows/watchdog.yml` (cron :07/:37) reads `log/guard.json`, `guard/version.json` and rules' `notify`, alerts via ntfy, keeps its state in the data repo `log/watchdog.json`. Use `[skip ci]` for commits that don't change the app.

## Version (bump both)
`app/build.gradle` → `versionCode` / `versionName`, and `Checker.VERSION`. README "New in x.y" section.

## Files (app/src/main/java/com/wordshredder/guard/)
| File | What |
|---|---|
| GuardService.java | Foreground service: check loop (bg executor), 0.8 s watch tick (main thread), all overlays (`showWin` builds every window), night/lock/punishment window (`stickyCheck`, `showSticky`), alerts (`showOverlay`), messages (`showMsg`), clips (`showClip`) |
| Pop.java | Pop-up behaviour per kind from rules `pop.{kind}` — defaults MUST equal `POP_DEF` in wordshredder index/admin/parent |
| Checker.java | Fetches rules + status, `syncVideo` (downloads Studio media: alert, yeti, cheat, goodnight, goodmorning, border, lock_on, mom/dad_pun_on, punTypes) |
| Control.java | `lockWhy`, `sleepState`, blocked apps, essential apps |
| Control.hint | the line under the lock window's title: what opens the phone (same words as `ctlHint` in wordshredder shared.js) |
| PunClock.java | ⏱ live punishment clock View (frame `clock.img` or res/drawable-nodpi/punclock.webp; geometry = `PCLK_G` in the pages) |
| Pun.java | Running punishment (`why`, `current`, `left`; 🎲 random-time ones via `sched` = `punSched` in the pages; `awakeMs` is slow for long runs — cache it) |
| Msg.java | Mom/Dad messages, media download cache (`Msg.media`) |
| Usage.java, Notify.java, Updater.java, Prefs.java, MainActivity.java, BootReceiver.java | usage stats, notifications, self-update, prefs (incl. Guard PIN `pin`), setup UI, boot |

## No Android SDK in Claude's sandbox
Syntax check only: `javac -d /tmp/jc -proc:none app/src/main/java/com/wordshredder/guard/*.java 2>&1 | grep error: | grep -vE "does not exist|cannot find symbol|cannot access|does not override"` (empty = no syntax errors). The real compile is the GitHub Action: `gh run list -R Niksky1984/shredder-guard -L 1`, `gh run watch <id> -R Niksky1984/shredder-guard --exit-status`.

## Rules
- Config comes signed from `wordshredder-data/rules.json` (never edit it by hand).
- Overlays must never block calls/alarm for long: long windows have 📞 Phone, `phoneBusy()` hides them, no KEEP_SCREEN_ON for long windows.
- Main-thread work in the watch tick must stay cheap.
