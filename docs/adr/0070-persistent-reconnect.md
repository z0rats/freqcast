# ADR-0070: Keep retrying network playback failures until playback is stopped

Status: Superseded by ADR-0071 · Area: playback · Supersedes ADR-0025

**Decision.** `PlaybackSession` retries retryable network errors, recorder errors, and unexpected stream ends without an overall attempt limit while playback remains active. Retry delay grows exponentially from 2 seconds and caps at 30 seconds. Only 30 seconds of actual playback resets the delay; reaching `STATE_READY` alone is not enough. A manual stop, station change, or service teardown invalidates scheduled retries by attempt id. Non-retryable player errors still stop playback.

**Because.** A finite retry budget can expire during an extended outage and leave the listener needing to press Play after connectivity returns.

**Accepting.** The foreground service and periodic network requests can remain active for an extended outage. The capped delay limits retry frequency; users can stop playback or rely on the sleep timer to end it.

**Rejected.**
- Stop after a fixed number of attempts — leaves playback stopped after a sufficiently long outage.
