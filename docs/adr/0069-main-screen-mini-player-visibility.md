# ADR-0069: Mini-player visibility is a user preference

Status: Accepted · Area: ui / main screen

**Decision.** `SettingsStore.showMiniPlayer` defaults to `true` and is controlled in Settings → General. On a phone, the bottom mini-player is shown only when a current station exists and this setting is on. When it is off, the station list/grid still toggles playback as before; the active station gets a separate `Open full player` action, also available from the overflow menu if filtering hides that station. The wide-screen detail pane remains unchanged and has no mini-player or extra open-player action.

**Because.** List-first listeners want an unobstructed library, while others use the persistent controls to reach playback and timeshift features. The preference gives both groups a direct choice without changing the existing default.

**Accepting.** With the mini-player hidden, timeshift controls require opening the full player; adjacent-station skip is on that player (ADR-0074). The active item has one additional action.

**Rejected.**
- Remove the mini-player for everyone — changes the established default and removes useful controls for listeners who want them.
- Change the station row/tile tap to open the full player — would replace its established play/pause behavior; use a separate labeled action instead.
