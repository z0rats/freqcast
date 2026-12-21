# Playback architecture

`RadioPlaybackService`, its narrow `PlaybackController` seam, retry/reconnect, Android Auto, the home screen widget and AppFunctions — only relevant when the change touches playback. Reasons and rejected alternatives live in the cited ADRs (`docs/adr/`).

## Shape

```
callers without a bound service ──PlaybackCommands.start/stop──▶ RadioPlaybackService.onStartCommand
 (Activities pre-bind, widget, alarm,                               │ parse(intent) → Command.Start/Stop
  AppFunctions, ServiceBackedPlaybackController)                    ▼
Compose UI ──PlaybackController (toggle, seek, sleep, clip)──▶  play(request, station, PlayOrigin)
                                                                    │ START_COMMAND / RESUME / IN_SESSION
Android Auto tap ──onAddMediaItems──┐                               ▼
notification skip ──switchToAdjacentStation──┴──────────────▶ applyPlayback()  (reentrant)
                                                                    │
                     PlaybackSession (pure): currentRequest, retry state, error signals
                                                                    │
                     playbackSnapshot: StateFlow ──▶ screens, widget (WidgetStateStore), notification
```

## Service core

- `playbackSnapshot: StateFlow<PlaybackSnapshot>` is the single source of truth for UI — screens, widget and notification collect it instead of polling. The service delegates to `playback/TimeshiftController` (buffer/seek for rewind-live; ADR-0017) and `playback/PlaybackStateStore`.
- Progressive streams use a bounded circular timeshift file: recording continues at capacity, old audio is evicted, and each new source opens at the live edge. Recorder failures and unexpected stream ends retry with capped backoff even if connectivity did not change; HLS behind-live-window recovery seeks to the default live position — ADR-0068.
- Process-death resume from `PlaybackStateStore`, only when the player is `STATE_IDLE` — ADR-0021. `onStartCommand` always calls `super` first (Media3 self-starts / media buttons); `onUpdateNotification` is a no-op so Media3 doesn't race `PlayerNotificationManager` — ADR-0056.
- `PlaybackRequest` (`stationName`, `streamUrl`, `customIcon`, `knownHls`; `PlaybackRequest.of(station)` / `.of(name, url, lookedUpStation)`) is the one value `startPlayback()`/`applyPlayback()` take; all per-stream state is on the pure `playback/PlaybackSession` — ADR-0022.
- Entry points and `PlayOrigin` click counting — ADR-0023. `radioBrowserUuid` and the `isHls` hint are resolved in `onStartCommand` via `repository.getStationByUrl()`, since `PlaybackCommands` only carries name/URL strings; Android Auto passes `station.isHls`/uuid straight from in-memory `cachedStations`. A start command whose URL is not a library station, an alarm, or the player/widget's remembered station is ignored. The refused start still calls `startForeground`, so the process stays up and a station already playing keeps going. A media controller cannot supply its own stream URI — ADR-0075.
- Reconnect attempts run for up to 5 minutes from the first consecutive failure; exponential backoff starts at 200 ms and is capped at 15 seconds. A validated default-network event immediately accelerates a pending retry (or retries an idle player), cancelling any scheduled delay. Backoff and the retry window reset after 30 seconds of actual playback; retries are keyed by attempt id — ADR-0071.
- `startForegroundWithNotification()` returns `Boolean`; `false` = give up — ADR-0026.

## PlaybackController seam

- UI never sees `RadioPlaybackService`; `ServiceBackedPlaybackController` + `FakePlaybackController`; `rememberPlaybackController()`; shared `ConnectionErrorToastEffect` — ADR-0024.
- `toggle()` is one pure `decideToggleAction()` comparing by URL, playing-check before network check — ADR-0024.
- `PlaybackActivity` from the mini player slides up (`slide_up_in.xml` + `stay.xml` via `ActivityOptionsCompat.makeCustomAnimation`); when the mini-player is hidden (ADR-0069), the active station's explicit open-player action is an alternate entry point. `finish()` is overridden to slide down (`slide_down_out.xml`, classic `overridePendingTransition` — API 34's `overrideActivityTransition` is above minSdk 29), covering every close path. Other entry points skip the slide-up but keep the slide-down.

## Notification

- Skip next/previous walk the station list via `TimeshiftSeekPlayer` → `switchToAdjacentStation`, serialized by `stationSwitchMutex` — ADR-0027. The full player uses the same walk through `PlaybackController.skipToNext`/`skipToPrevious` and hides the buttons when the library has fewer than two stations — ADR-0074.

## Android Auto

- `MediaLibraryService`, manifest/binding/session-in-`onCreate` requirements — ADR-0028. Flat browse tree via `onGetLibraryRoot`/`onGetChildren`/`onGetItem`.
- `buildMediaSession()` vs reentrant `applyPlayback()`; Auto taps never rebuild the session — ADR-0028. When `buildMediaSession(null)` runs (from `onCreate`), the session's `sessionActivity` intent carries no station extras; `PlaybackActivity` reads the live station once bound.
- Auto `onAddMediaItems` → `resolveBrowseTap()` (reload browse cache on a miss; legacy `playFromMediaId` has no URI) and `TimeshiftSeekPlayer` swallows the session's follow-up `setMediaItems`. An id that is not a library station returns an empty list and is not played — ADR-0055, ADR-0075.
- Playback resumption (`PlaybackResumptionReceiver` + `onPlaybackResumption`): a play request with an empty queue — Android Auto's automatic playback, a headset play key, the system card after reboot — starts `PlaybackStateStore.lastPlayed()` when that URL is still in the library, via `PlayOrigin.SYSTEM_RESUMPTION` / `applyPlayback`. `isForPlayback = false` returns the browse item and does not start audio. Explicit stop clears the process-death record (`restore()`) and keeps `lastPlayed`. Connecting the car does not start audio by itself — ADR-0072.
- Settings → General "Play when the app opens" (off by default, or the last station, or one library station). `MainActivity` tries once per fresh open, after curated seeding, and only when the player is idle: nothing playing, buffering, or reconnecting. A leftover media item on a stopped player does not block it. Rotation does not try again; a new activity does, even in a warm process. Silent ringer and Do Not Disturb that blocks media spend the attempt with no toast. No validated network shows the network toast (airplane mode with Wi‑Fi still starts). A missing station plays nothing and is not replaced. The start does not count as a directory click and does not show the metered-data warning — ADR-0073.
- A file `customIcon` is attached as `artworkUri` (`IconStorage.contentUri`) and as `artworkData` (`IconStorage.artworkJpeg`, longer side ≤256px) on browse items and on the playing item. The URI is `content://<applicationId>.stationicons/icons/<uuid>.jpg`, opened by the exported `StationIconProvider` (UUID JPEG directly inside `filesDir/station_icons/`; `query` returns display name and size; `openAssetFile` reports the file length). Media3's legacy browser turns `artworkData` into the card bitmap and only copies `artworkUri` to the icon URI, which For you does not paint. The service still grants read to the browsing controller, connected session controllers, `com.google.android.projection.gearhead`, and `com.google.android.googlequicksearchbox` (the For you browser). Emoji-only stations have no Auto artwork — ADR-0061.

## Home screen widget

- `widget/RadioWidget.kt`: Glance `GlanceAppWidget` (`widget/RadioWidgetReceiver.kt` + `res/xml/radio_widget_info.xml`; `android:initialLayout` is a required-but-unused placeholder). Shows last-played/current station + play-pause + skip. Background, title and status use the resolved palette (`gradientStart`, `textPrimary`, `textHint`); a palette change in Settings calls `updateAll` (ADR-0066).
- Own state store, written on every `refreshSnapshot()` — ADR-0029.
- Buttons are `ActionCallback`s in `widget/WidgetActions.kt`: `TogglePlaybackAction` stops via `PlaybackCommands.stop` (an `ActionCallback` isn't a bound instance) or resumes; `NextStationAction`/`PreviousStationAction` use pure `util/StationNavigator.kt`, wrapping at both ends. `ActionCallback` needs a no-arg constructor, so each resolves `RadioStationRepository.create(context)` itself (ADR-0001).
- Testing: `RadioWidgetTest` uses `runGlanceAppWidgetUnitTest` against `internal` `RadioWidgetContent` (node-tree assertions). `WidgetActionsTest` calls `onAction()` directly, asserting via `shadowOf(application).nextStartedService`. Both, and `RadioPlaybackServiceAutoTest`'s next/prev test, hit the real `AppDatabase.getDatabase()` singleton — each sticks to a single `@Test` method and clears rows before seeding.

## AppFunctions (Android 16+)

- `appfunctions/RadioAppFunctionService.kt`'s `BaseRadioAppFunctionService` (`@AppFunctionServiceEntryPoint`; methods use `@AppFunctionDeclaration` — `@AppFunction` is a runtime interface as of 1.0.0-beta01). KSP generates the concrete service + manifest `<service>`/schema XML. Exposes `playStation(stationName)` (case-insensitive name match) / `stopPlayback()` via `PlaybackCommands` — no new playback path. `@RequiresApi(36)`, no back-port. `findStationByName` is `internal` for a plain JUnit test. `res/xml/app_metadata.xml` uses `appfn:instructions` (renamed from `appfn:description` in beta01).
- Manual verification (agents never drive a device — see AGENTS.md): `adb shell cmd appfunctions list-app-functions --packageName com.freqcast`, then `adb shell cmd appfunctions execute-app-function` with a JSON payload, or ask an Android 16+ device's Gemini "play <station name> on Freqcast".
