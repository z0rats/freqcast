package com.freqcast.ui.playback

import androidx.media3.common.PlaybackException
import com.freqcast.ui.PlaybackRequest

/** Outcome of a [PlaybackSession] decision; the caller acts on it without touching the session's fields directly. */
sealed class RetryDecision {
    data class RetryNow(
        val attemptId: Long,
    ) : RetryDecision()

    data class RetryAfter(
        val delayMs: Long,
        val attemptId: Long,
    ) : RetryDecision()

    /** A non-retryable error: the session has already marked itself broken; the caller stops playback. */
    object GiveUp : RetryDecision()

    object NoAction : RetryDecision()
}

/**
 * All of [com.freqcast.ui.RadioPlaybackService]'s per-stream state and the rules that change it:
 * which station is playing, the reconnection state machine (capped exponential
 * backoff, a monotonic attempt id that invalidates a scheduled retry once a newer
 * [onPlaybackStarted] - a fresh play, or a station switch - has superseded it), and the two
 * connection-error signals the UI reads ([connectionErrorAt], [isConnectionBroken]). The service
 * reports events in and executes the decisions that come back; it holds none of this state itself.
 * Pure: no Android or ExoPlayer dependency beyond reading a [PlaybackException]'s code, so every rule
 * here is testable as plain Kotlin, without booting the service.
 */
class PlaybackSession(
    private val clock: () -> Long = System::currentTimeMillis,
    private val monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    /**
     * The station currently playing, or the last one played. Deliberately survives [onStopped]:
     * the service's `getCurrentStationName()` and the widget both keep naming the last-played
     * station after an explicit stop.
     */
    var currentRequest: PlaybackRequest? = null
        private set

    /**
     * Timestamp of the last connection failure (recorder I/O error or non-retryable player error), or null
     * if none has happened yet. Never reset back to null - consumers react to the value
     * *changing*, since a new failure simply overwrites it (drives a one-shot Toast).
     */
    var connectionErrorAt: Long? = null
        private set

    /**
     * Whether the current stream is in a give-up state. Unlike [connectionErrorAt], flips back to
     * false on the next [onPlaybackStarted], or the mini player would show ERROR forever after the
     * first failure of the session.
     */
    var isConnectionBroken: Boolean = false
        private set

    /** True while waiting for a retry (drives the "reconnecting" notification text). */
    var isPendingRetry: Boolean = false
        private set

    /** Whether a stream is active for retry purposes - false before the first play and after [onStopped]. */
    private var isActive = false
    private var currentAttemptId = 0L
    private var retryBackoffAttempt = 0
    private var stablePlaybackStartedAtMs: Long? = null
    private var retryWindowStartedAtMs: Long? = null

    /** The active stream's URL, for display use (e.g. the widget) - null once stopped. */
    fun activeStreamUrlOrNull(): String? = currentRequest?.streamUrl?.takeIf { isActive }

    /** Call when a stream starts loading (a fresh play, or a retry of the same stream). Returns the new attempt id. */
    fun onPlaybackStarted(
        request: PlaybackRequest,
        isRetry: Boolean = false,
    ): Long {
        currentAttemptId++
        currentRequest = request
        isActive = true
        isPendingRetry = false
        isConnectionBroken = false
        stablePlaybackStartedAtMs = null
        if (!isRetry) {
            retryBackoffAttempt = 0
            retryWindowStartedAtMs = null
        }
        return currentAttemptId
    }

    /**
     * Tracks actual playback, not merely a stream reaching READY. A brief successful connection
     * must not reset the backoff before the stream proves stable.
     */
    fun onIsPlayingChanged(isPlaying: Boolean): Boolean {
        if (isPlaying) {
            if (stablePlaybackStartedAtMs == null) stablePlaybackStartedAtMs = monotonicClock()
            return false
        } else {
            return finishStablePlaybackPeriod()
        }
    }

    /** Resets retry state after sustained playback if the delayed callback still belongs to this attempt. */
    fun onPlaybackStable(attemptId: Long): Boolean {
        if (attemptId != currentAttemptId || !isActive) return false
        return finishStablePlaybackPeriod()
    }

    /** Decides how to react to a player error. */
    fun onPlaybackError(error: PlaybackException): RetryDecision {
        finishStablePlaybackPeriod()
        if (!isRetryableNetworkError(error)) return giveUp()
        if (!isActive) return RetryDecision.NoAction
        return scheduleRetry()
    }

    /**
     * A recorder-level I/O failure with no [PlaybackException] to classify. Schedule recovery
     * directly; the Android network callback may never fire if the station server alone failed.
     */
    fun onRecorderError(): RetryDecision {
        finishStablePlaybackPeriod()
        connectionErrorAt = clock()
        if (!isActive) return RetryDecision.NoAction
        return scheduleRetry()
    }

    /** A live stream may end without a player error (for example, an upstream closes cleanly). */
    fun onPlaybackEnded(): RetryDecision {
        finishStablePlaybackPeriod()
        if (!isActive || isPendingRetry) return RetryDecision.NoAction
        return scheduleRetry()
    }

    /** Decides how to react to the network coming back, given whether the player is currently idle. */
    fun onNetworkAvailable(isPlayerIdle: Boolean): RetryDecision {
        if (!isActive) return RetryDecision.NoAction
        if (retryWindowRemainingMs() == 0L) return giveUp()
        if (isPendingRetry) return RetryDecision.RetryNow(currentAttemptId)
        if (!isPlayerIdle) return RetryDecision.NoAction
        startRetryWindowIfNeeded()
        advanceRetryBackoff()
        return RetryDecision.RetryNow(currentAttemptId)
    }

    /** Remaining time in the current continuous-failure retry window, or null before a failure. */
    fun retryWindowRemainingMs(): Long? {
        val startedAtMs = retryWindowStartedAtMs ?: return null
        return (MAX_RETRY_WINDOW_MS - (monotonicClock() - startedAtMs)).coerceAtLeast(0L)
    }

    /** Gives up when a scheduled retry reaches the end of its window; stale callbacks are ignored. */
    fun onRetryWindowExpired(attemptId: Long): RetryDecision {
        if (attemptId != currentAttemptId || !isActive) return RetryDecision.NoAction
        if (retryWindowRemainingMs() != 0L) return RetryDecision.NoAction
        return giveUp()
    }

    /** Returns the request to replay for [attemptId], or null if a newer attempt (or a stop) has since superseded it. */
    fun attemptRetry(attemptId: Long): PlaybackRequest? {
        if (attemptId != currentAttemptId || !isActive) return null
        return currentRequest
    }

    /**
     * Manual stop, a give-up, or service teardown: invalidates any in-flight retry and clears
     * retry state. [currentRequest] and the error signals survive - see their docs.
     */
    fun onStopped() {
        currentAttemptId++
        isActive = false
        retryBackoffAttempt = 0
        isPendingRetry = false
        stablePlaybackStartedAtMs = null
        retryWindowStartedAtMs = null
    }

    private fun giveUp(): RetryDecision {
        connectionErrorAt = clock()
        isConnectionBroken = true
        isPendingRetry = false
        return RetryDecision.GiveUp
    }

    private fun scheduleRetry(): RetryDecision {
        if (isPendingRetry) return RetryDecision.NoAction
        startRetryWindowIfNeeded()
        val remainingMs = retryWindowRemainingMs() ?: return giveUp()
        if (remainingMs == 0L) return giveUp()
        val delayMs = minOf(retryDelayMs(advanceRetryBackoff()), remainingMs)
        isPendingRetry = true
        return RetryDecision.RetryAfter(delayMs, currentAttemptId)
    }

    private fun startRetryWindowIfNeeded() {
        if (retryWindowStartedAtMs == null) retryWindowStartedAtMs = monotonicClock()
    }

    private fun advanceRetryBackoff(): Int {
        retryBackoffAttempt = (retryBackoffAttempt + 1).coerceAtMost(MAX_BACKOFF_ATTEMPT)
        return retryBackoffAttempt
    }

    private fun finishStablePlaybackPeriod(): Boolean {
        val startedAtMs = stablePlaybackStartedAtMs ?: return false
        stablePlaybackStartedAtMs = null
        if (monotonicClock() - startedAtMs < STABLE_PLAYBACK_RESET_MS) return false
        retryBackoffAttempt = 0
        retryWindowStartedAtMs = null
        return true
    }

    companion object {
        private const val MAX_BACKOFF_ATTEMPT = 8
        private const val BASE_RETRY_DELAY_MS = 200L
        private const val MAX_RETRY_DELAY_MS = 15_000L
        private const val MAX_RETRY_WINDOW_MS = 5 * 60_000L
        internal const val STABLE_PLAYBACK_RESET_MS = 30_000L

        /** Exponential backoff (200ms, doubling per attempt, then capped at 15s) for a 1-based retry attempt. */
        internal fun retryDelayMs(attempt: Int): Long {
            val delay = BASE_RETRY_DELAY_MS * (1L shl (attempt - 1).coerceIn(0, MAX_BACKOFF_ATTEMPT - 1))
            return delay.coerceAtMost(MAX_RETRY_DELAY_MS)
        }

        /** All IO/network error codes in media3 (2000–2010): timeout, connection failed, reset, unspecified, etc. */
        internal fun isRetryableNetworkError(error: PlaybackException): Boolean {
            val code = error.errorCode
            return code in 2000..2010
        }
    }
}
