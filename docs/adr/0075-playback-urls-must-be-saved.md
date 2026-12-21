# ADR-0075: A start command plays only a URL the user already saved

Status: Accepted · Area: playback

**Decision.** `allowsPlaybackUrl` is the gate for `PlaybackCommands` start intents and for `PlaybackActivity` extras. A URL is allowed when it is a library `streamUrl`, a wake-up alarm's stored `streamUrl`, or the URL already remembered by `PlaybackStateStore` (in progress or last played) or `WidgetStateStore`. `RadioPlaybackService.onStartCommand` ignores any other start. A refused start still calls `startForeground`: an idle player drops that promotion, and a station already playing keeps its notification. `PlaybackActivity` does not adopt those extras and does not auto-play them. `onAddMediaItems` returns an empty list when the id is not a library station. `absorbControllerSetMediaItems` never forwards a controller `MediaItem` to ExoPlayer; a library id is started through `playFromBrowseTree` instead.

**Because (scar).** `PlaybackActivity` and `RadioPlaybackService` are exported (ADR-0044, ADR-0028). A start intent played whatever URL was in the extras, and `onAddMediaItems` handed an unknown `MediaItem`'s URI back to the session. Found in the intent-security audit: any installed app could start a stream the user had never saved. A refused `startForegroundService` that skips `startForeground` also kills the process, including a station that is already playing.

**Supersedes.** The "swallow only when the item has no URI" bound of ADR-0055.

**Accepting.** A URL that is not saved anywhere does not play, including one typed only into another app's intent. Process-death resume still uses the null-intent path (ADR-0021) and is not re-checked here. Android Auto still plays library ids (ADR-0055).

**Rejected.**
- A signature permission on `PlaybackActivity` — shortcuts are launched by the system launcher, not by a sister app (ADR-0044).
- Refusing alarm and widget URLs that are no longer in the library — those copies are how a deleted station's alarm and the widget's last station still start.
