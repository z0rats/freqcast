# ADR-0073: Opening the app can start the last station or one chosen station

Status: Accepted · Area: playback / settings

**Decision.** Settings → General, "Play when the app opens", default off. The other values are the last station (`PlaybackStateStore.lastPlayed()`, only if that URL is still in the library) or one station pinned by id. `MainActivity` attempts this once per fresh open (a new activity with no saved state), after curated seeding, and only when `shouldStartLaunchPlayback` is true: not playing, not buffering, not reconnecting. A stopped player may still hold the previous media item; that does not count as busy. `LaunchPlaybackGate` records that this process already attempted, so a configuration change and a process-death restore do not start audio again. The start goes through `PlaybackCommands` with `countClick = false` (`PlayOrigin.APP_LAUNCH`). No network shows the existing network toast and spends the attempt. Silent ringer, and Do Not Disturb set to none, alarms, or priority without media, spend the attempt with no toast. Airplane mode is not special: Wi‑Fi still starts playback, and no validated network uses the network toast. A deleted pin plays nothing and the settings row says the station was removed. The metered-data warning does not gate this (ADR-0052).

**Because.** A listener asked to have a specific station, or the last one, start when they open Freqcast. Android Auto's own play command is a different trigger (ADR-0072) and stays independent.

**Accepting.** Returning to an already-open app, or rotating the phone, does not start playback, including after the user just stopped it. A fresh open does, even when the process survived. Enabling the setting does not start playback until the next open. Offline, or in a quiet ringer/Do Not Disturb mode, the attempt is spent. A directory station started this way does not increment Radio Browser's click count. Mobile data is not confirmed again. Vibrate mode still starts playback, because media stays audible.

**Rejected.**
- Start on every `onResume` — returning from another app, or from Settings, would restart a station the user had just stopped.
- Fall back from a deleted pin to the last station, or from "last" to the first row — the row would play something the user did not choose.
- Gate it on the metered-data dialog — an alarm is not gated (ADR-0052), and this is the same kind of opt-in. A dialog on every open would cancel the point of the setting.
- Count it as a directory click — it is not a tap on a Discover result.
- Treat any current media item as "already playing" — `stopPlayback` pauses and leaves the item, so the next open of a still-warm process would skip and only a later process death would play.
- One attempt per process with no exception for a new activity — swipe-away often keeps the process, so the first reopen would do nothing.
- Block on the airplane-mode toggle — Wi‑Fi in airplane mode is a normal validated network. No network already skips.
- Block on vibrate mode — the ringer is haptic, media volume is unchanged.
