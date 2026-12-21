# ADR-0044: Two dynamic App Shortcuts into an exported `PlaybackActivity`

Status: Accepted · Area: shortcuts

**Decision.** `util/AppShortcuts.kt` publishes ≤2 dynamic shortcuts: last-played station (`PlaybackStateStore`) and first in list order, deduped. Always the auto-generated emoji, never `customIcon`. `AppShortcuts.refresh()` runs from `LaunchedEffect(allStations)` in `MainScreen`. Intents target `PlaybackActivity` with `EXTRA_AUTO_PLAY = true`, so `PlaybackActivity` is `android:exported="true"`.

**Accepting.**
- A shortcut can lag until the user reopens `MainActivity` (no dedicated observer).
- `PlaybackActivity` stays exported. An extras URL that the user never saved is ignored (ADR-0075).

**Rejected.**
- Gating `PlaybackActivity` behind a signature permission — the launcher, not a sister app, starts shortcuts. An extras URL the user never saved is ignored (ADR-0075).
