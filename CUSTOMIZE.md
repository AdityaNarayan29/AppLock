# AppLock (love edition): how it works and how to change it

## Everyday changes: no rebuild

### Love notes, colour, hearts → `love-notes.json`
Edit `love-notes.json` on GitHub (✏️ → Commit). Phones pick it up within about 30 minutes, the next time a locked app opens.

| Field | What it does |
|---|---|
| `messages` | Random message during the day |
| `morning` | Shown 5 AM–noon (optional) |
| `night` | Shown 9 PM–5 AM (optional) |
| `special` | `"MM-dd"` → message for that day only (birthday, anniversary…) |
| `hearts` | `true` / `false`: floating hearts on the lock screen |
| `color` | Accent colour of the lock screen text and hearts, e.g. `"#FF5C8A"` |
| `since` | Date you got together, `"2018-08-26"`: shows "N days of us" and fills `{days}` / `{years}` in messages |
| `nightMode` | `true` / `false`: Starry Night look (navy, gold, stars, moon) from 9 PM to 5 AM |
| `nightColor` | Accent colour at night, e.g. `"#F2C14E"` (gold) |

`special` days can have one message or a list (one is picked at random). Messages can use `{days}` (days together) and `{years}`.

Keep the quotes and commas exactly as in the example. A broken file is ignored and the last good notes stay.
The app only *downloads* this file; it never sends anything from the phone.

## App changes: automatic update

Any other commit to `master` makes GitHub Actions build a signed APK and publish it under **Releases**.
Each phone shows **"Update available"** the next time App Lock opens (or **Settings → Check for updates**), downloads it and installs it over the old version. PIN and settings are kept.

- **The commit message is the "what's new" text** in the update popup.
- Only the newest release is offered; it includes every earlier change.
- Edits to `love-notes.json` or `.md` files don't make a new release.
- First update only: Android asks to allow "Install unknown apps" for App Lock.

### Signing key (important)
`keystore/release.jks` is encrypted. Its password lives only in the GitHub secret **`KEYSTORE_PASSWORD`** (repo → Settings → Secrets and variables → Actions).
**Keep a copy of the password somewhere safe.** If it's lost, future updates can't install over the current app.

## How the app works

- **Detection: Usage Stats** (default). App Lock checks which app is in front about 7 times a second.
  Accessibility mode also exists, but UPI/payment apps refuse payments while it's on. It, Shizuku and Anti-Uninstall are under **Settings → Advanced → Show**.
- **Lock screen: "Midnight Rose"** (`features/lockscreen/love/MidnightRoseLockScreen.kt`), used for every PIN lock.
  Fingerprint prompt opens first; "Use PIN" shows the PIN screen.
- **Unlock duration:** default 1 minute, counted from when you *leave* an app.
- **Theme: "Rose Glass"** (`ui/theme/Theme.kt`): always dark, rose accent.
- **Permissions:** Usage access (detect apps), Display over other apps (draw the lock), Internet (love notes + updates only), Install unknown apps (updates only).

## Code pointers

| What | Where |
|---|---|
| App name | `app/src/main/res/values/strings.xml` → `app_name` |
| Love-notes address | same file → `love_notes_url` |
| Repo updates come from | same file → `update_repo` |
| Lock screen design | `features/lockscreen/love/MidnightRoseLockScreen.kt` |
| Love notes + floating hearts | `features/lockscreen/love/LoveNotes.kt` |
| App colours | `ui/theme/Theme.kt` (`RoseGlassColors`, `roseGlowBackground`) |
| In-app updater | `features/update/Updater.kt` |
| Build + release | `.github/workflows/android.yml` |

Original project: https://github.com/aload0/AppLock (MIT licence; keep `LICENSE`).
To pull in their updates: GitHub → your repo → **Sync fork**, then fix any conflicts.
