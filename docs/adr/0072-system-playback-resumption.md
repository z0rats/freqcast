# ADR-0072: System playback resumption plays the last station still in the library

Status: Accepted · Area: playback / Auto

**Decision.** `PlaybackResumptionReceiver` (a Media3 `MediaButtonReceiver`) is exported for `ACTION_MEDIA_BUTTON` and starts the service only when `PlaybackStateStore.lastPlayed()` is non-null. `MediaLibrarySession.Callback.onPlaybackResumption` loads that URL from Room. `isForPlayback = false` returns the station's browse `MediaItem` and does not start audio. `isForPlayback = true` calls `play(..., PlayOrigin.SYSTEM_RESUMPTION)` — `applyPlayback`, no session rebuild, no directory click — and returns that item so `TimeshiftSeekPlayer` swallows the follow-up `setMediaItems` (ADR-0055). A URL that is no longer in the library fails the future; when playback was requested, the player is emptied after a foreground promotion so a media-button start does not time out and Media3's follow-up `play()` cannot start a raw source. `save()` writes both the in-progress record and `lastPlayed`. `clear()` removes only the in-progress record (ADR-0021). `lastPlayed()` falls back to that record when the newer keys are absent, and `clear()` copies it across on the first stop after an upgrade.

**Because.** Android Auto's "Automatically play music" sends play to the last media app. Media3 calls `onPlaybackResumption` when the player has no item. The default future fails, so a cold service stays silent. The in-progress record is cleared on stop, so that play would also stay silent after the user stopped the radio before driving.

**Accepting.** The same callback answers a headset play button and the system resumption card after reboot. The receiver is exported, as Media3 requires; it ignores anything other than a media-button play. Connecting the car does not start audio. Opening the app starts audio only when the user turned on launch playback (ADR-0073). A removed station does not play. `lastPlayed` survives stop, and a process-death null intent still reads `restore()` only, so a stopped station is not resurrected that way.

**Rejected.**
- Start playback from `onCreate` or when Auto binds — car docs forbid audio the user or the car did not request.
- Return the URL and let ExoPlayer `setMediaItems` — drops timeshift and the HLS source (ADR-0055).
- Resume from the in-progress record only — an explicit stop would leave the car with nothing to play.
- `PlayOrigin.RESUME` — rebuilds the session inside the callback. `IN_SESSION` — counts a directory click.
