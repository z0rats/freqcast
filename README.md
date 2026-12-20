<p align="center">
  <img src="docs/icon-192.png" alt="Freqcast icon" width="96" />
</p>

# Freqcast — Internet Radio Player

[![codecov](https://codecov.io/gh/z0rats/freqcast/branch/master/graph/badge.svg)](https://codecov.io/gh/z0rats/freqcast)
[![F-Droid](https://img.shields.io/f-droid/v/com.freqcast)](https://f-droid.org/packages/com.freqcast/)

🌐 **[freqcast website & feature docs](https://z0rats.github.io/freqcast/)**

A modern open-source Android internet radio player that finds streams from station websites.

I built Freqcast because I couldn't find a radio app that stayed simple. Most alternatives either include ads, depend on proprietary station catalogs, or make adding custom stations harder than it should be.

Freqcast is fully local, requires no account, and works with standard HTTP/HTTPS streams and HLS. The goal is simple: if a station has a public stream, you should be able to listen to it without fighting the app.

### ✨ What makes it different?

Most radio apps expect you to manually find the actual stream URL.

Freqcast lets you paste the station's website instead. It first checks Radio Browser, then scans the website itself, discovers a playable stream, verifies that it works, and adds it to your library. In many cases, you never have to hunt for a .mp3, .aac, or .m3u8 URL yourself.

<p align="center">
  <img src="docs/demo.gif" alt="Adding a station by pasting its website link" width="280" />
</p>

## ✨ Features

- ➕ **Paste a station website instead of hunting for a stream URL** — Freqcast automatically discovers and verifies the playable stream whenever possible
- 🔎 **Discover stations** — search the Radio Browser directory by name, genre (with offline tag autocomplete), country, language, or "near me", and add results straight to your library
- 🎁 Starts you off with a handful of curated stations — swipe any of them away if they're not your taste
- 🔁 Background playback retries network interruptions for up to 5 minutes, with backoff starting at 200 ms and capped at 15 seconds
- ⏪ Timeshift for compatible streams, and export the last few minutes as an audio clip to share (MP3/AAC streams)
- 🎶 Live ICY metadata
- 😴 Sleep timer and multiple wake-up alarms
- 🏠 Home screen widget and Android Auto — with the car's automatic playback on, connecting starts the last station
- ⏭️ Previous/next station buttons on the full player, wrapping through the library
- ▶️ Optionally start the last station, or one you pick, when you open the app (Settings → General). Stays quiet in silent mode and Do Not Disturb
- 🤖 Play or stop a saved station via Gemini and other AI assistants, without opening the app (Android 16+)
- 📤 Import/export station lists (JSON, OPML, M3U, PLS) and share single stations
- ↕️ Drag to reorder your station list; launcher shortcuts for your last-played and top stations
- 🧩 Switch the library to a grid of icons: tap to play or stop, long-press to share, edit or delete
- 🎛️ Choose whether the main screen shows a mini-player; when hidden, open the full player from the active station
- 📱 Tablet and foldable layouts
- 🌐 Localized into English, Russian, Spanish and Simplified Chinese
- 🎨 Dark theme with a choice of accent: amber, night, sea, pine, violet or rose

## Why Freqcast?

Internet radio is one of those technologies that has quietly survived for decades, but the Android ecosystem around it has become surprisingly fragmented.

I wanted a player that simply plays internet radio well, stores everything locally, supports modern Android APIs, and makes adding stations effortless—even when all you have is the station's homepage.

Freqcast started as that personal project and gradually evolved into a fully featured open-source player.

## 📲 Install on your phone

<a href="https://f-droid.org/packages/com.freqcast/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="80"></a>

Get it from [F-Droid](https://f-droid.org/packages/com.freqcast/), or grab the latest APK from the [Releases](../../releases) page — both are the same signed build (F-Droid verifies it reproducibly), so you can switch between them without reinstalling. No Play Store listing. 🎉

Requires **Android 10 (API 29)** or higher.

## 🔨 Set up for development

1. 🧬 Clone the repo and open it in Android Studio (or use ./gradlew directly — the wrapper is committed)
2. ☕ Requires **JDK 24** and **Gradle 9.0+** (bundled via the wrapper)
3. 🏗️ Build: ./gradlew build, or ./gradlew installDebug to install on a connected device/emulator
4. 🧰 make wraps common tasks: make format, make lint, make test, make build, make check, make run

### 🧪 Testing & coverage

```bash
./gradlew test
./gradlew verifyRoborazziDebug
./gradlew koverHtmlReportDebug
```

📊 Coverage is uploaded to [Codecov](https://codecov.io/gh/z0rats/freqcast) on every push/PR (informational, not a merge gate). CI (.github/workflows/ci.yml) also runs ktlintCheck ✅ and builds the debug APK 🏗️ on every push/PR; release.yml builds and signs 🔏 a release APK on version tags.

## 🔐 Permissions

| Permission | Why |
|---|---|
| INTERNET, ACCESS_NETWORK_STATE | 🌐 stream playback, connectivity checks |
| FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PLAYBACK | 🔁 background playback |
| POST_NOTIFICATIONS | 🔔 media notification (Android 13+) |
| WAKE_LOCK | 🔋 keep the network alive while playing with the screen off |
| RECEIVE_BOOT_COMPLETED, SCHEDULE_EXACT_ALARM | ⏰ wake-up alarms survive reboot and fire at the exact time |
| ACCESS_COARSE_LOCATION | 📍 only used for Discover's "near me" search; sent for that one search, never stored |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | 🪫 lets Settings' "Disable battery optimization" open the system dialog, so OEM battery savers don't kill background playback; nothing changes unless you confirm it |

## 💖 Support

If you'd like to support development, see [FUNDING.md](FUNDING.md) (Boosty / crypto).

## 📄 License

Licensed under [GPL-3.0](LICENSE) — free to use, modify, and distribute, including commercially. Modified or redistributed versions must also be released under GPL-3.0 with source available.
