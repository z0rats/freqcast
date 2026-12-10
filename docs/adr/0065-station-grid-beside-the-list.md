# ADR-0065: The station library toggles between the list and an icon-and-name grid

Status: Accepted · Area: ui / main screen

**Decision.** The main-screen header has a list/grid toggle next to Discover. The choice is `SettingsStore.stationListIsGrid` (default `false`, the list). The grid is `LazyVerticalGrid` with `GridCells.Adaptive(108.dp)` of `StationGridItem`: icon and name. A cell tap toggles that station the same way a row does (`onStopPlayback` when `isPlaying`, otherwise `onStationItemPlayClick`, metered warning on start — ADR-0052, ADR-0063). A long-press opens share, edit and delete; a curated station has no Edit (ADR-0054). Switching layouts is the shared-bounds morph, unless Settings turns that animation off (ADR-0067). Drag-to-reorder (ADR-0008) and swipe-to-reveal stay on the list. The swipe hint (ADR-0013) plays only while the list is showing. The track title stays on the row and on `NowPlayingBottomBar`; a grid cell does not repeat it.

**Because.** A listener asked for a RadioDroid-style grid where a tap plays and the next tap stops. The tap already stops (ADR-0063). What was missing is the denser layout, and an icon with no name is unreadable here: several stations fall back to the same emoji.

**Accepting.** Order cannot be changed from the grid. Actions there are a long-press menu, not a swipe. The one-time swipe hint waits until the list is on screen.

**Rejected.**
- Icons only, as in RadioDroid — stations that share an emoji cannot be told apart, and a second tap there calls play again instead of stopping.
- Two-column cards that keep the subtitle — barely denser than the list, and the swipe still has to be reinvented.
- Drag-to-reorder on the grid — `DragDropState` is a vertical `LazyColumn` gesture, and a long-press drag would fight the action menu.
- The toggle buried in the overflow menu — the point of the request is switching without a detour.
