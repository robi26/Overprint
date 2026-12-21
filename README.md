# Overprint

Overprint is an Android app for viewing endurance activities: maps, heatmaps, calendars, and training stats. It does not record workouts. Import FIT / GPX / TCX files or download from Garmin Connect.

Not affiliated with Garmin.

## Requirements

| Requirement | Notes |
|---|---|
| **Android Studio** (Otter 3 / 2025.2.3 or newer) | Needed for AGP 9. Older Studio can still sync from the command line. |
| **JDK 25** | Fine for running Gradle 9.1. Android Studio can keep this as the Gradle JDK. |
| **Android SDK 35** | Platform + build-tools; Studio installs these on first Gradle sync |
| **Device or emulator** | API 26+ (Android 8.0) |

The Gradle wrapper is **9.1.0**, which supports running on JDK 25. App code still compiles to **JVM 21** bytecode — that is the newest class-file version Android’s D8/R8 dexer accepts.

Optional accounts:

- **Garmin Connect** — sign in in Settings with email and password to download activities. Garmin can change these APIs without notice.
- **FIT / GPX / TCX files** — export from Garmin Connect or copy off a watch; no account required.

## Open in Android Studio

1. File → Open → this project folder
2. Let Gradle sync (first time downloads the Android Gradle Plugin and dependencies).
3. Run the `app` configuration on an emulator or phone.

From a machine that already has the SDK:

```bat
gradlew.bat assembleDebug
gradlew.bat installDebug
```

If `local.properties` is missing, Android Studio writes `sdk.dir=...` automatically. You can also create it:

```
sdk.dir=C:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
```

## What’s included

- **Activities** — list, search, sport filter, Garmin refresh
- **Detail** — summary, street map with metric-coloured track (tap opens it full screen; there, a double tap zooms in, and double-tap-and-drag down or up zooms in or out), graphs, laps, HR and power zones, best rolling splits; the menu reads the activity's original file again (so data a newer version can read shows up) or saves it, without asking Garmin when the file is stored
- **Calendar** — month grid with sport-coloured dots
- **Stats** — week / month / YTD / all-time, distance trends, histograms, HR vs pace scatter, year filter
- **Health** — Garmin daily totals and all-day curves, including nightly HRV (overnight average, 7-day average, baseline band and status, plus the night's 5-minute readings) and sleep (time per stage, score and rating, bedtime and wake time, body battery gained overnight, with stacked stage bars and a bedtime chart over time), plus a Training tab with Garmin's training status and load, load focus, weekly intensity minutes against the goal, VO2 max (running and cycling), fitness age and race predictions; older days whose detail charts Garmin has offloaded can be reloaded per day and are then stored locally. Each day shows whether its stored copy is complete: a day counts as complete once Garmin's data for it reaches midnight and its totals and curves were fetched after that. Each sync fetches incomplete recent days again when the watch has uploaded since, Refresh on a day fetches it again at any time, and Settings → Refresh incomplete days fetches every earlier day that isn't complete (pacing its requests, and waiting and continuing when Garmin asks it to slow down; a day with a curve Garmin failed to send stays incomplete). A day Garmin itself never got all of, asked for after the watch had uploaded past its end, is shown as incomplete at Garmin and isn't fetched again
- **Heatmap** — all GPS tracks on OpenStreetMap, layer menu (streets / dark / none, heat, tracks), zoom filters the list
- **Settings** — metric/imperial, appearance, Garmin login, file import, demo data, max HR and FTP, original files, backup and restore
- **Original files** — Overprint keeps the original file of every activity it downloads or imports (FIT, GPX or TCX), gzipped in app storage. Settings → Original files → Choose folder picks a folder, for example one Syncthing shares, and from then on a plain copy of each file goes there as `<yyyy-MM-dd>_<activity id>.<ext>` (Copy missing files to folder fills in the rest). Import from folder brings them back, for example on a new phone: files named that way complete or recreate their activity, and any other FIT, GPX or TCX file in the folder is imported. Neither import adds an activity Overprint already has: the same file (recognised by its content, whatever its name or the folder it was picked from) or the same activity in another file (starting within a minute and lasting about as long, such as a FIT downloaded from Garmin Connect for a synced activity) is reported as already there, and becomes that activity's original file if it has none yet (for a Garmin activity only a FIT). Download missing FIT files fetches the file of each Garmin activity synced before Overprint kept them, pacing its requests. The files are not part of the backup or of Android's cloud backup
- **Backup** — Settings → Export backup writes one zip with all activities, health and training data and settings (never the Garmin login, the original files or the chosen folder). Restore from backup replaces everything with it and restarts the app; backups from older app versions are migrated, backups from newer ones are refused. The zip holds `manifest.json`, `settings.json` and `overprint.db`, a plain SQLite file you can open with any SQLite tool

First launch loads **demo activities** around Zürich so the UI is usable immediately.

## Architecture

Kotlin, Jetpack Compose, Room, OkHttp. FIT files are decoded in-app (session / lap / record messages). Garmin sync signs in through Garmin SSO and downloads activity files.

## License

MIT. See `LICENSE`.
