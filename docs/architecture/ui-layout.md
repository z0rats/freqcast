# UI layout & presentation conventions

Station icons, theming/dimens, orientation/window-size branching, drag-to-reorder and other Compose-layer conventions — only relevant when touching layout/theming/list code. Reasons and rejected alternatives live in the cited ADRs (`docs/adr/`).

## Station list: drag-to-reorder

```
long-press on any card (whole LazyColumn is the detector; disabled while searchQuery is non-blank)
  onDragStart  → draggingItemKey = station id, draggingItemInitialOffset captured once
  onDrag       → draggedDistance += offset.y            (nothing else)
  every frame  → settle(): find swap target by leading edge → onMove → MainViewModel.moveStation() (in-memory)
                           auto-scroll via state.scrollBy(overscroll)
  onDragEnd    → MainViewModel.persistStationOrder() → updateSortOrder(orderedIds) (@Transaction)
render: isDragging = station.id == draggingItemKey → elevated Card/border, graphicsLayer { translationY }, zIndex(1f)
```

- `ui/components/DragDropState.kt`, hand-rolled — ADR-0008.
- `settle()` at most once per frame — ADR-0009.
- Dragged item found by key, never index — ADR-0010.
- Leading-edge swap test — ADR-0011.
- Order source of truth (`sortOrder ASC, id ASC`) — ADR-0007.

## Station row playback

- Tapping a `StationItem` row toggles that station (metered-connection warning on start — ADR-0052, ADR-0063). There is no play/pause icon on the row; that control lives on `NowPlayingBottomBar`. When Settings → General hides the mini-player (ADR-0069), the active list row or grid tile gets a separate, labeled action to open the full player; its tap still toggles playback. The overflow menu also offers the full player in this mode, so search filtering the active station cannot hide the only entry point. A tap while swipe-reveal is open only closes the reveal. Long-press drag is unchanged (ADR-0008).
- The header toggles that list with a grid (`StationGridItem`, `GridCells.Adaptive(108.dp)`), remembered in `SettingsStore.stationListIsGrid` (default list). A grid cell tap toggles the same way. A long-press opens share/edit/delete (no Edit when `isCurated`). The switch is a shared-bounds morph unless Settings → General → "Animate list and grid" is off, in which case the layouts swap with no shared-transition scope (ADR-0067). Drag-to-reorder and swipe-to-reveal stay on the list only — ADR-0065.

## Station icons

- `RadioStation.customIcon` = emoji or image file path (leading `/` is `IconStorage.isImagePath()`'s discriminator; every render site falls back to the emoji if the file is missing). Default: `util/EmojiGenerator`. Override via `ui/components/StationIconPickerDialog.kt` (emoji, or photo picker → `IconStorage.saveImage()` ≤512px JPEG in `filesDir/station_icons/`). Shown in `StationCard`, `StationGridItem`, `PlaybackScreen`'s `StationArt`, the notification large icon (`getCurrentLargeIcon()`), and — for a file icon only — Android Auto via `artworkUri` plus a 256px `artworkData` JPEG (ADR-0061); not in the mini-player cards (width goes to the name). `AddStationViewModel` deletes only the *replaced* file, only once `save()` commits — no cleanup on cancel (accepted orphan leak). Directory favicons backfill async (discovery.md); curated icons are bundled (ADR-0012).

## Theming & dimens

- `ui/theme/Dimens.kt`: `Spacing` (4/8/16/24dp — use only where a value already matches exactly) and `AppShapes` (`extraSmall`=8dp icon controls, `medium`=16dp buttons/fields/chips, `large`=24dp primary cards, `extraLarge`=40dp pill mini-player cards), wired into `MaterialTheme(shapes = AppShapes)`. Reference `MaterialTheme.shapes.large`/`Spacing.md`, not new `RoundedCornerShape(Ndp)`/raw `.dp` literals.
- Theme colors come from `resolveTheme(preference, systemIsDark)` (`ThemePalettes`, ADR-0066) into `LocalFreqcastColors`. Screens read the composable tokens (`glass_accent`, `card_surface`, `screen_scrim`, …). v1 has six dark palettes (`amber` default, `night`, `sea`, `pine`, `violet`, `rose`); each palette's `light` column is null, and a light or system request falls back to that dark column. `SettingsStore.themeModeKey` / `themePaletteKey` hold the choice; the settings UI writes `dark` only. `isNightMode` (the same `UI_MODE_NIGHT_YES` bit as `isSystemInDarkTheme()`) is the only night-mode read, used by `FreqcastTheme` and the widget. Status-bar icon color is `FreqcastColors.appearanceLightSystemBars`.
- Every `Switch` uses `freqcastSwitchColors()` — Material3's default checked track (`primary`) sits too close to `glass_accent`, hiding the thumb.
- A rounded `shape` + `.clickable()`/ripple: clip before the click handler, or ripple paints the rectangular bounds past the corners. Prefer `Card(onClick = ..., border = ...)`; for plain `Box`/`Row`, `.clip(shape).clickable(...)`.

## Orientation & window size

- `ui/theme/WindowInfo.kt`: `isLandscape()` — ADR-0050 (only `PlaybackScreen` branches; 600dp card-list cap; `TimeInput` fallback). `NowPlayingBottomBar` is a fixed 80dp in either orientation when enabled; Settings → General can hide it on phones (ADR-0069).
- `isWideScreen()` (≥840dp) two-pane `MainScreen` — ADR-0051. `StationListPane` holds the Discover chip/overflow-menu row, search field and list/empty state; `NowPlayingContent` is `PlaybackScreen`'s content without `Scaffold`/`TopAppBar`/back button. Both show previous/next station buttons beside play/pause when the library has at least two stations — ADR-0074.

## Main screen wiring

- `StationListActions` (`MainScreen.kt`) bundles the 8 list callbacks; `MainActivity` builds a partial instance and `MainScreen` `.copy()`s in `onStationShareClick`/`onStationItemPlayClick` (they need Compose state). `MainScreen`'s own signature takes only `onAddStationClick`, `onPlayStation`, `onNowPlayingClick`, `playbackController`, `onResume`, plus `stationListActions`.
- Metered-connection warning on a direct play tap only (the station row) — ADR-0052, ADR-0063. **Settings screen** (`SettingsActivity`): General (language picker, mini-player visibility — ADR-0069, list/grid animation, metered warning, timeshift buffer size), Backup (Export/Import — backup.md; "Restore curated stations" — ADR-0012), Support (feedback email/GitHub, version + update check — ADR-0014).
- Swipe-to-reveal hint on the first curated station — ADR-0013.

## Accessibility (TalkBack)

- One `PlaybackStatus` → spoken-label mapping, live-region track title, merge only the name+status column — ADR-0053. The station card's click is labeled Pause or Play (ADR-0063). Full-player skip buttons use the same previous/next station labels as the widget (ADR-0074).
