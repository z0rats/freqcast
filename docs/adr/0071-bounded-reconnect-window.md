# ADR-0071: Bound reconnect attempts to a five-minute window

Status: Accepted · Area: playback · Supersedes ADR-0070

**Decision.** `PlaybackSession` retries retryable network errors, recorder errors, and unexpected stream ends for at most five minutes from the first consecutive failure. Delays start at 200 ms, double per attempt, and cap at 15 seconds. When the default network becomes validated, the service immediately accelerates a pending retry (or retries an idle player), cancelling any scheduled delay. It schedules a deadline that stops playback when the window expires, even if a connection attempt remains pending. Thirty seconds of actual playback resets both the backoff and the retry window; reaching `STATE_READY` alone does not count. Manual stop, station change, or service teardown invalidates retries by attempt id. Non-retryable player errors still stop playback.

**Because.** Automatic recovery is useful for temporary outages, but unbounded background retries can keep the playback service and network requests active indefinitely.

**Accepting.** A network outage longer than five minutes requires the listener to start playback again. The 15-second cap permits up to four retry starts per minute during a prolonged outage.

**Rejected.**
- Retry every 200 ms throughout the outage — creates up to five connection attempts per second and can keep the service active without a bound.
- Retry indefinitely with capped backoff — still keeps the service active indefinitely.
