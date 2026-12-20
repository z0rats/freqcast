# ADR-0074: Full player skip buttons walk the station list

Status: Accepted · Area: ui / playback

**Decision.**
- `NowPlayingContent` shows previous/next station buttons beside play/pause on `PlaybackScreen` and the wide-screen detail pane, using the same `sortOrder` walk as the notification and widget (`StationNavigator`, wrap at both ends — ADR-0007, ADR-0027).
- The buttons are omitted when the library has fewer than two stations.
- `PlaybackController.skipToNext` / `skipToPrevious` call `RadioPlaybackService.switchToAdjacentStation`. The metered-connection warning stays on a direct station-row tap (ADR-0052).

**Because.**
- The full player is where listening happens, including when the mini-player is hidden (ADR-0069) and on the two-pane layout, and it previously had no way to change station.
- With one station, next/previous can only restart the same stream. Hidden buttons keep that screen as a single play control; disabled arrows would advertise an action that cannot succeed.

**Accepting.** The mini-player still changes station by swipe and does not wrap; the full-player buttons wrap, matching notification/widget skip.

**Rejected.**
- Show disabled skip buttons for a one-station library — they occupy the transport row without a reachable action.
- Stop at the first/last station instead of wrapping — notification and widget skip already wrap, and a radio skip that dies at the end of the list is harder to use one-handed.
- Reuse the mini-player swipe on the full player as the only skip affordance — the gesture is invisible, and TalkBack needs a labeled control.
