# ADR-0067: The list/grid switch is a short crossfade

Status: Accepted · Area: ui / main screen

Supersedes the shared-bounds morph in ADR-0065. The grid itself is unchanged.

**Decision.** `StationBrowser` swaps the list and the grid with `AnimatedContent` (fade in 150ms, fade out 120ms). There is no `SharedTransitionLayout` and no per-station `sharedBounds`. `IconStorage.decodeBitmap` keeps the decoded bitmap in an 8MB `LruCache` keyed by path and drops that entry in `delete`.

**Because.** The morph janked on a phone with the six curated stations, worst in the first moments after launch (scar). `SharedTransitionLayout` is a `LookaheadScope`, so the list was measured twice on every layout pass, not only during the switch. The switch then kept both lazy layouts alive for 520ms and drew each full `StationItem` into the shared-element overlay. The grid's `remember` is a new composition, and `decodeBitmap` called `BitmapFactory.decodeFile` on the main thread with no cache, so the same JPEGs were decoded again on every switch.

**Accepting.** Stations no longer fly from a row into a cell. For the length of the fade both layouts are composed, including the list's per-frame drag settle loop. The cache can serve a bitmap after the file was removed by something other than `IconStorage.delete`.

**Rejected.**
- Keeping the shared-bounds morph and only caching bitmaps — the overlay and the lookahead pass stay, and those were the stall.
- An instant swap with no fade — correct, and harsher than the cost of a 150ms crossfade of six rows.
- Decoding icons on a background thread — the cache removes the repeated decode; the first decode of a small JPEG is not the stall the morph was.
