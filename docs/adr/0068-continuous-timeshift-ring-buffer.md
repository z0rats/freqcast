# ADR-0068: Keep progressive radio playback continuous with a bounded ring buffer

Status: Accepted · Area: playback

**Decision.** Progressive streams are recorded into a fixed-capacity circular file buffer. The recorder continues when full, overwriting the oldest bytes; live playback opens at the latest write position, and seeks/clip exports use logical byte positions over the retained window. Recorder I/O failures and unexpected stream ends retry with the existing capped backoff without waiting for a connectivity transition. HLS recovery from a behind-live-window error seeks to the player's default live position.

**Because.** (scar) Reports showed radio playback stopping around the configured buffer window and resuming behind live. The former append-only recorder stopped at its size cap, causing the data source to signal end-of-input; recorder-only failures could also wait indefinitely for an Android network callback that never arrived.

**Accepting.** Older audio is evicted once the configured window fills. Ring-buffer reads and clip copies are serialized with writes to prevent observing bytes while their physical slots are being overwritten.

**Rejected.**
- Unbounded recording — exceeds the user's configured storage limit.
- Reconnect only when the buffer fills — needlessly interrupts playback and discards rewind history at each limit.
