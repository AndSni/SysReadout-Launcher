# SysReadout Launcher

**A minimal Android launcher that turns your home screen into a live system monitor.**

A short list of your apps sits in front of a terminal-style readout of the phone:
pinned status rows, monitor tables and a scrolling event log, optionally dressed as
an old CRT terminal. Built for people who like to know what their phone is doing.
SRL for short.

<p>
<img src="metadata/en-US/images/phoneScreenshots/01_green_p1.png" width="190" alt="Green P1 preset: green phosphor terminal with CRT curvature, processes and connections from Shizuku">
<img src="metadata/en-US/images/phoneScreenshots/02_pages_1.png" width="190" alt="Home page 1 of 3 with its own gradient wallpaper">
<img src="metadata/en-US/images/phoneScreenshots/05_swipe.png" width="190" alt="Swiping between home pages">
<img src="metadata/en-US/images/phoneScreenshots/04_pages_3.png" width="190" alt="Home page 3 of 3 with an image wallpaper">
<img src="metadata/en-US/images/phoneScreenshots/07_clean.png" width="190" alt="A clean home screen: no status bar and the log switched off">
</p>

From a full CRT terminal to a plain list of apps: every look, the log and each effect can be switched on or off.

## Features

**Launcher**
- Pinned apps as text entries, as many as fit the screen; a searchable drawer (prefix, initials, substring; opens a single match by itself), which also lists shortcuts you add from other apps (e.g. web pages from Chrome), can search your contacts and fall back to a Google search when nothing matches (both off by default). Settings and imported fonts can be backed up to a file and restored.
- Optional home pages (up to 5), each with its own app list; swipe left or right to change page, with an optional loop and a `[2/3]` indicator, and the clock and date on every page or one. Off by default.
- Custom wallpaper: a colour, a gradient or your own image with a dim setting, instead of the preset's background; each home page can have its own, with a fade or slide between pages. Off by default.
- Gestures: up for apps, down for notifications, left/right for an app you choose, double-tap to lock, long-press for settings.
- Hidden apps, renaming, work profiles.
- Safe mode: should it ever crash twice right after starting, it comes back as a plain launcher until you resume, with the crash report under settings › about.

**Readout**
- 52 optional status rows: CPU, memory, swap, thermal headroom, battery current and watts, network speed, Wi-Fi and mobile signal (spelled out, never drawn as bars), IP, storage, build properties, GPU, sensors, sunrise, moon phase and more. Choose and order them yourself, with blank lines between them if you like.
- An editable banner header with live placeholders (`{year}`, `{device}`, `{android}`…).
- An event stream: network and power changes, installs, app switches, background services.
- Two layouts: **classic** (rows, tables and stream in fixed places) or **feed**, one header-free list where new lines push older ones off the screen and lines already showing update in place.

**System monitor** (each part optional)
- **Shell access through [Shizuku](https://shizuku.rikka.app/) or root** (optional, with a guided setup under settings › shell access): processes by CPU or memory, every connection per app with the server's name (reverse DNS lookups through your network's DNS server, made by Shizuku's helper or, when Shizuku can't start it, by the app; *hostnames* switch under settings › log), wakelocks, per-app battery drain, temperatures, per-core load, system errors from logcat. Once connected it can switch on the other access below in one tap.
  On a rooted phone you can choose *root* as the method instead of Shizuku: SysReadout asks the root manager once and then runs the same fixed list of read-only commands as superuser (reverse DNS lookups are then made by the app).
- **Usage access:** screen time, unlocks, traffic per app, data used this month.
- **Notification access:** a notification log and per-app table, and what's playing.
- **DNS monitor:** a local VPN that carries only DNS, showing which app looks up which server.
- **Location / phone / Bluetooth / activity:** GPS fix and satellites per constellation, serving cell and 5G/LTE-CA details, connected Bluetooth devices with battery, steps.

**Look**
- 12 presets (including green-phosphor and amber DOS terminals, synthwave neon and an all-red night mode) plus your own.
- 11 bundled fonts and your own .ttf/.otf, with size, weight, spacing, case and colour per element, plus line spacing for the log and banner (auto keeps the font's own spacing).
- OLED black: pure black background over any theme.
- Option to hide the status bar (a swipe from the top edge still shows it briefly) and to set the gap under the camera.
- CRT effects: glow, scanlines, curvature, vignette, colour fringe, flicker, grain.
- Lock screen: your own image, or a snapshot of the log redrawn whenever the screen turns off.

Everything is explained in the **[user manual](docs/MANUAL.md)**.

## Install

- **F-Droid:** submitted and in review ([fdroiddata!50444](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/50444)).
- **GitHub:** download the APK from the [latest release](https://github.com/AndSni/SysReadout-Launcher/releases/latest) and open it (allow "install unknown apps").

Then make it your home screen: **Settings › Apps › Default apps › Home app › SysReadout**.

Requires Android 8.0 (API 26) or newer; curvature and colour fringe need Android 13.

## Permissions

Nothing beyond the basics is used until you switch on the feature that needs it, and runtime permissions are requested at that moment.

| Permission | Used for | When |
|---|---|---|
| Network state, Wi-Fi state | connection type, IP, Wi-Fi signal rows | install-time, no prompt |
| Change Wi-Fi state | asking for a fresh scan for the *nearby networks* row | install-time |
| Expand status bar | swipe down for notifications | install-time |
| Request delete packages | *uninstall* in the drawer's long-press menu (Android still asks you to confirm) | install-time |
| Set alarm | tapping the clock opens your alarms | install-time |
| Query all packages | real app names for system processes, connections and traffic | install-time |
| Set wallpaper | lock-screen image or log snapshot | only if you choose it |
| Internet | the optional DNS monitor, which relays your apps' own lookups to your network's own DNS servers (no public fallback); with shell access, the optional reverse DNS lookups of connection addresses when Shizuku can't start the app's helper or root is the method (otherwise the helper makes them) | only if you switch them on (*hostnames* is on by default) |
| Usage access | screen time, traffic, app switches | you grant it in Android settings |
| Notification access | notification row, stream and table | you grant it in Android settings |
| Accessibility (lock service) | double-tap to lock; reads no screen content | you enable it in Android settings |
| Location | GPS, satellites, Wi-Fi name, nearby networks, cell tower, sunrise rows | asked when you switch one on |
| Phone | 5G/LTE link details | asked when you switch it on |
| Bluetooth connect | connected devices and their battery | asked when you switch it on |
| Physical activity | step count | asked when you switch it on |
| Contacts | *search contacts* in the drawer; read into memory only, never saved or sent | asked when you switch it on |
| Bluetooth (Android ≤ 11) | reading whether Bluetooth is on | install-time on old Android |
| Root (optional) | runs the same fixed list of commands as superuser, only if you choose it | only if you choose *root* under settings › shell access; your root manager asks |

## Privacy

No ads, no analytics, no tracking, no accounts. Everything is read on the phone and kept in memory while the home screen is visible; nothing is written anywhere except your settings (and, if SysReadout crashes, the last crash report, which stays on the phone until you share or delete it). The log stops when the home screen isn't visible.

## Support SysReadout

SysReadout is free, open source and has no ads, and it stays that way. If you like it, you can help:

- ☕ **[Buy me a coffee on Ko-fi](https://ko-fi.com/asnidev).** No account needed: pay with
  Google Pay, Apple Pay, a card or PayPal.
- ⭐ Star this repository and tell others about it.
- Report bugs and ideas in [Issues](https://github.com/AndSni/SysReadout-Launcher/issues).

## Build

Requirements: JDK 17 or 21, Android SDK (compileSdk 36).

```sh
./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
```

The Gradle root is the repository root; the app module is `app/`.

### Release signing

Release builds are signed from a `keystore.properties` file at the repository root, which is **not** in git:

```properties
storeFile=/absolute/path/to/sysreadout-release.jks
storePassword=…
keyAlias=sysreadout
keyPassword=…   # PKCS12 keystores: same as storePassword
```

Without it, `assembleRelease` produces an unsigned APK (what F-Droid's build server does). CI gets the same values from repository secrets (`RELEASE_KEYSTORE_B64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`).

### Releasing a version

1. Bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`.
2. Add `metadata/en-US/changelogs/<versionCode>.txt`.
3. Commit and push to `main`; CI publishes a rolling [`latest`](https://github.com/AndSni/SysReadout-Launcher/releases/tag/latest) release.
4. Put the full hash of that commit into `.fdroid.yml` (`commit:`), update `versionName`, `versionCode`, `CurrentVersion`, `CurrentVersionCode`, commit and push.
5. Tag the release commit `vX.Y.Z` and push the tag. `release-tag.yml` publishes a permanent release whose `SysReadout-Launcher.apk` is what F-Droid compares its own build against (`Binaries`, `AllowedAPKSigningKeys` in `.fdroid.yml`).

Signing certificate SHA-256: `03873cc1869db581465c718d15b58d7f80999dec058ff21617b58267760a91bb`

## Credits

- Fonts (licences in [`app/src/main/assets/licenses`](app/src/main/assets/licenses), also viewable in the app under settings › about):
  JetBrains Mono, IBM Plex Mono, Space Mono, Share Tech Mono, VT323, Major Mono Display, Press Start 2P and Silkscreen under the SIL Open Font License 1.1;
  Px437 IBM VGA 8x16 by VileR ([int10h.org](https://int10h.org/oldschool-pc-fonts/)) under CC BY-SA 4.0.
  The "SR" in the app icon is drawn from VT323's glyphs.
- [Shizuku](https://github.com/RikkaApps/Shizuku-API) API (MIT), [Haze](https://github.com/chrisbanes/haze) (Apache-2.0), AndroidX and Jetpack Compose (Apache-2.0).
- Inspired by [Olauncher](https://github.com/tanujnotes/Olauncher) and [mLauncher](https://github.com/CodeWorksCreativeHub/mLauncher).

## License

GPL-3.0 — see [`LICENSE`](LICENSE).
