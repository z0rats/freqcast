# ADR-0067: The list/grid morph can be turned off

Status: Accepted · Area: ui / main screen

Supersedes the shared-bounds morph as the only switch in ADR-0065. The grid itself is unchanged.

**Decision.** With `SettingsStore.animateStationLayout` on (the default), `StationBrowser` uses `SharedTransitionLayout` and `sharedBounds` on each station, 520ms, and the containers fade (220ms in, 180ms out). The setting is the switch "Animate list and grid" in Settings → General. Off, the list and the grid swap with no `SharedTransitionLayout` at all. `MainViewModel.loadStations()` re-reads the flag, because Settings is a separate activity and returning to the library already reloads stations. `IconStorage.decodeBitmap` keeps the decoded bitmap in an 8MB `LruCache` keyed by path and drops that entry in `delete`.

**Because.** The morph janked on a phone with the six curated stations, worst in the first moments after launch (scar). It is still the motion the switch is for. A reduced icon-only flight was tried and felt worse. The stall is the lookahead scope and the overlay of the whole row, so the opt-out has to leave that scope, not shorten the tween. The grid's `remember` is a new composition, so without a cache `decodeBitmap` called `BitmapFactory.decodeFile` on the main thread again on every switch.

**Accepting.** The morph stays on until someone turns it off, including on a phone where it already stutters. For the 520ms both layouts are composed, including the list's per-frame drag settle loop. The cache can serve a bitmap after the file was removed by something other than `IconStorage.delete`.

**Rejected.**
- A Performance screen for this one switch — General already holds the other display preferences.
- Default off — the morph is the intended switch; the setting is the escape hatch.
- An icon-only `sharedElement` instead of `sharedBounds` on the row — smoother, and it no longer looked like the original morph.
- Decoding icons on a background thread — the cache removes the repeated decode; the first decode of a small JPEG is not the stall the morph was.
