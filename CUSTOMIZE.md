# Customizing AppLock

Every change follows the same 3 steps:
1. Edit a file (on GitHub: open the file → ✏️ pencil icon → edit → **Commit changes**).
2. GitHub Actions builds the app automatically (repo → **Actions** tab, wait ~5–10 min).
3. Open the finished run → **Artifacts** → download the APK → install it over the old one.

> Keep the same repo/fork every time so updates install over the old app without losing settings.

---

## 1. App name
File: `app/src/main/res/values/strings.xml` (line 2)
```xml
<string name="app_name">App Lock</string>
```
Change `App Lock` to any name.

## 2. Lock-screen text
Same file, `app/src/main/res/values/strings.xml`:

| Line | Default text | What it is |
|---|---|---|
| 65 | `Unlock %1$s` | Title on the lock screen (`%1$s` = app name, e.g. "Unlock WhatsApp"). Keep `%1$s` if you want the app name shown. |
| 68 | `Enter password to continue` | Text under the PIN boxes |
| 290 | `Draw pattern to continue` | Text when pattern lock is used |

Example: `<string name="enter_password_to_continue">Hi love ❤️ enter your PIN</string>`

Emojis work. If the text has an apostrophe, write it as `\'` (e.g. `It\'s you`).

## 3. Colours
File: `app/src/main/java/dev/pranav/applock/ui/theme/Theme.kt`

By default the app uses **the phone's wallpaper colours** (Android 12+ "dynamic colour").
On Samsung that means: change the wallpaper / *Settings → Wallpaper and style → Color palette* and the app follows — no code change needed.

To force your own colour, change `dynamicColor: Boolean = true` to `false` and replace the two colour lines:
```kotlin
darkTheme -> darkColorScheme(primary = Color(0xFFFF80AB))
else -> expressiveLightColorScheme().copy(primary = Color(0xFFE91E63))
```
and add `import androidx.compose.ui.graphics.Color` at the top.
Colour codes: `0xFF` + a hex colour (pink `E91E63`, purple `9C27B0`, red `F44336`, blue `2196F3`).

## 4. Icon
Files:
- `app/src/main/res/drawable/ic_launcher_background.xml` — background colour/shape
- `app/src/main/res/mipmap-*/ic_launcher_foreground.*` — the symbol in front

Easiest way: in Android Studio, right-click `res` → **New → Image Asset**, pick any picture/clipart (e.g. a heart), and it generates all sizes. Or ask Claude to swap it for you.

## 5. Install side-by-side with the original (optional)
File: `app/build.gradle.kts`
```kotlin
applicationId = "dev.pranav.applock"
```
Change to something unique (e.g. `dev.pranav.applock.custom`) if you want this version to install **next to** the official AppLock instead of replacing it. Pick once and don't change it again, or updates won't install over the old version.

---

## Getting updates from the original developer
On your fork's GitHub page click **Sync fork → Update branch**. Your changes stay; GitHub rebuilds the app.
Upstream: https://github.com/aload0/AppLock
