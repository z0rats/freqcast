package com.freqcast.ui.playback

import androidx.media3.common.PlaybackException
import com.freqcast.ui.PlaybackRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Robolectric only for PlaybackException's constructor (media3 model classes throw "not mocked"
// on the plain Android stub jar) - PlaybackSession itself has no Android dependency.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PlaybackSessionTest {
    private var now = 1_000L
    private var elapsedMs = 10_000L
    private lateinit var session: PlaybackSession

    @Before
    fun setup() {
        session = PlaybackSession(clock = { now }, monotonicClock = { elapsedMs })
    }

    private fun playbackException(errorCode: Int) = PlaybackException("test", null, errorCode)

    private fun request(
        url: String = "https://example.com/stream",
        knownHls: Boolean? = false,
    ) = PlaybackRequest(stationName = "Test FM", streamUrl = url, customIcon = null, knownHls = knownHls)

    @Test
    fun `retryDelayMs doubles from 200ms per attempt and caps at 15s`() {
        assertEquals(200L, PlaybackSession.retryDelayMs(1))
        assertEquals(400L, PlaybackSession.retryDelayMs(2))
        assertEquals(800L, PlaybackSession.retryDelayMs(3))
        assertEquals(1_600L, PlaybackSession.retryDelayMs(4))
        assertEquals(3_200L, PlaybackSession.retryDelayMs(5))
        assertEquals(6_400L, PlaybackSession.retryDelayMs(6))
        assertEquals(12_800L, PlaybackSession.retryDelayMs(7))
        assertEquals(15_000L, PlaybackSession.retryDelayMs(8))
        assertEquals(15_000L, PlaybackSession.retryDelayMs(10))
    }

    @Test
    fun `isRetryableNetworkError is true only for IO error codes 2000 through 2010`() {
        assertTrue(PlaybackSession.isRetryableNetworkError(playbackException(2000)))
        assertTrue(PlaybackSession.isRetryableNetworkError(playbackException(2010)))
        assertFalse(PlaybackSession.isRetryableNetworkError(playbackException(1999)))
        assertFalse(PlaybackSession.isRetryableNetworkError(playbackException(2011)))
        assertFalse(
            PlaybackSession.isRetryableNetworkError(
                playbackException(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW),
            ),
        )
    }

    @Test
    fun `onPlaybackError on a non-network error gives up immediately and marks the session broken`() {
        session.onPlaybackStarted(request())

        val decision = session.onPlaybackError(playbackException(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))

        assertEquals(RetryDecision.GiveUp, decision)
        assertTrue(session.isConnectionBroken)
        assertEquals(now, session.connectionErrorAt)
    }

    @Test
    fun `onPlaybackError schedules one retry per playback attempt`() {
        val attemptId = session.onPlaybackStarted(request())

        val first = session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter
        assertEquals(200L, first.delayMs)
        assertEquals(attemptId, first.attemptId)
        assertTrue(session.isPendingRetry)
        // Backing off isn't a failure yet - neither error signal fires.
        assertNull(session.connectionErrorAt)
        assertFalse(session.isConnectionBroken)

        assertEquals(RetryDecision.NoAction, session.onPlaybackError(playbackException(2000)))
        assertEquals(RetryDecision.NoAction, session.onRecorderError())
        assertTrue(session.isPendingRetry)

        session.onPlaybackStarted(request(), isRetry = true)
        val second = session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter
        assertEquals(400L, second.delayMs)
    }

    @Test
    fun `onPlaybackError keeps retrying with capped backoff after repeated failures`() {
        session.onPlaybackStarted(request())

        repeat(12) { index ->
            val retry = session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter

            assertEquals(PlaybackSession.retryDelayMs(index + 1), retry.delayMs)
            assertFalse(session.isConnectionBroken)
            session.onPlaybackStarted(request(), isRetry = true)
        }
    }

    @Test
    fun `connectionErrorAt changes on each give-up and survives a stop`() {
        session.onPlaybackStarted(request())
        session.onPlaybackError(playbackException(1))
        val first = session.connectionErrorAt
        session.onStopped()
        assertEquals(first, session.connectionErrorAt)

        now += 5
        session.onPlaybackStarted(request())
        session.onPlaybackError(playbackException(1))

        assertEquals(now, session.connectionErrorAt)
    }

    @Test
    fun `isConnectionBroken survives a stop but clears on the next play`() {
        session.onPlaybackStarted(request())
        session.onPlaybackError(playbackException(1))
        session.onStopped()
        assertTrue(session.isConnectionBroken)

        session.onPlaybackStarted(request())

        assertFalse(session.isConnectionBroken)
    }

    @Test
    fun `brief playback does not reset retry backoff`() {
        session.onPlaybackStarted(request())
        repeat(3) {
            session.onPlaybackError(playbackException(2000))
            session.onPlaybackStarted(request(), isRetry = true)
        }

        session.onIsPlayingChanged(isPlaying = true)
        elapsedMs += 29_999L
        session.onIsPlayingChanged(isPlaying = false)

        assertEquals(1_600L, (session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter).delayMs)
        assertEquals(5 * 60_000L - 29_999L, session.retryWindowRemainingMs())
    }

    @Test
    fun `30 seconds of actual playback resets retry backoff`() {
        session.onPlaybackStarted(request())
        repeat(5) {
            session.onPlaybackError(playbackException(2000))
            session.onPlaybackStarted(request(), isRetry = true)
        }

        session.onIsPlayingChanged(isPlaying = true)
        elapsedMs += 30_000L
        session.onIsPlayingChanged(isPlaying = false)

        assertNull(session.retryWindowRemainingMs())
        assertEquals(200L, (session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter).delayMs)
    }

    @Test
    fun `retry window stops scheduling attempts after five minutes`() {
        session.onPlaybackStarted(request())
        val first = session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter
        assertEquals(200L, first.delayMs)

        session.onPlaybackStarted(request(), isRetry = true)
        elapsedMs += 5 * 60_000L - 100L
        val lastScheduled = session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter
        assertEquals(100L, lastScheduled.delayMs)

        elapsedMs += lastScheduled.delayMs
        assertEquals(RetryDecision.GiveUp, session.onRetryWindowExpired(lastScheduled.attemptId))
        assertTrue(session.isConnectionBroken)
        assertFalse(session.isPendingRetry)
    }

    @Test
    fun `a fresh play resets backoff but retrying the same stream preserves it`() {
        session.onPlaybackStarted(request())
        repeat(5) {
            session.onPlaybackError(playbackException(2000))
            session.onPlaybackStarted(request(), isRetry = true)
        }
        assertEquals(6_400L, (session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter).delayMs)

        session.onPlaybackStarted(request(), isRetry = true)
        assertEquals(12_800L, (session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter).delayMs)

        session.onPlaybackStarted(request("https://example.com/other-stream"))
        assertEquals(200L, (session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter).delayMs)
    }

    @Test
    fun `attemptRetry replays the whole request while the attempt id is still current`() {
        val original = request(knownHls = true)
        val attemptId = session.onPlaybackStarted(original)

        assertEquals(original, session.attemptRetry(attemptId))
    }

    @Test
    fun `attemptRetry returns null once a newer attempt has superseded it`() {
        val staleAttemptId = session.onPlaybackStarted(request("https://example.com/stream-a"))
        // User switches stations before the stale attempt's delayed retry fires.
        session.onPlaybackStarted(request("https://example.com/stream-b"))

        assertNull(session.attemptRetry(staleAttemptId))
    }

    @Test
    fun `attemptRetry returns null for an attempt that switched away and back to the same url`() {
        val staleAttemptId = session.onPlaybackStarted(request("https://example.com/stream-a"))
        session.onPlaybackStarted(request("https://example.com/stream-b"))
        // Switches back to the same URL as the stale attempt - a stream-url equality guard alone
        // would wrongly treat this as still current; the attempt id must not.
        session.onPlaybackStarted(request("https://example.com/stream-a"))

        assertNull(session.attemptRetry(staleAttemptId))
    }

    @Test
    fun `onStopped invalidates any in-flight retry but keeps the last request`() {
        val played = request()
        val attemptId = session.onPlaybackStarted(played)
        session.onPlaybackError(playbackException(2000))
        assertTrue(session.isPendingRetry)

        session.onStopped()

        assertFalse(session.isPendingRetry)
        assertNull(session.attemptRetry(attemptId))
        assertNull(session.activeStreamUrlOrNull())
        // Still names the last-played station (widget, getCurrentStationName).
        assertEquals(played, session.currentRequest)
    }

    @Test
    fun `onRecorderError schedules retry without waiting for network availability`() {
        session.onPlaybackStarted(request())

        val decision = session.onRecorderError()

        assertEquals(RetryDecision.RetryAfter(200L, 1L), decision)
        assertEquals(now, session.connectionErrorAt)
        assertTrue(session.isPendingRetry)
        assertFalse(session.isConnectionBroken)
    }

    @Test
    fun `onPlaybackEnded schedules a retry and ignores duplicate end signals while pending`() {
        val attemptId = session.onPlaybackStarted(request())

        assertEquals(RetryDecision.RetryAfter(200L, attemptId), session.onPlaybackEnded())
        assertEquals(RetryDecision.NoAction, session.onPlaybackEnded())
    }

    @Test
    fun `onNetworkAvailable retries immediately when a retry is pending`() {
        val attemptId = session.onPlaybackStarted(request())
        session.onPlaybackError(playbackException(2000)) // sets isPendingRetry

        val decision = session.onNetworkAvailable(isPlayerIdle = false)

        assertEquals(RetryDecision.RetryNow(attemptId), decision)
        session.onPlaybackStarted(request(), isRetry = true)
        assertEquals(400L, (session.onPlaybackError(playbackException(2000)) as RetryDecision.RetryAfter).delayMs)
    }

    @Test
    fun `onNetworkAvailable retries after a recorder error`() {
        session.onPlaybackStarted(request())
        session.onRecorderError()

        assertTrue(session.onNetworkAvailable(isPlayerIdle = false) is RetryDecision.RetryNow)
    }

    @Test
    fun `onNetworkAvailable retries when the player is idle even without a pending flag`() {
        session.onPlaybackStarted(request())
        assertTrue(session.onNetworkAvailable(isPlayerIdle = true) is RetryDecision.RetryNow)
    }

    @Test
    fun `onNetworkAvailable is a no-op when nothing is pending and the player isn't idle`() {
        session.onPlaybackStarted(request())
        assertEquals(RetryDecision.NoAction, session.onNetworkAvailable(isPlayerIdle = false))
    }

    @Test
    fun `onNetworkAvailable is a no-op before anything has ever played or after a stop`() {
        assertEquals(RetryDecision.NoAction, session.onNetworkAvailable(isPlayerIdle = true))

        session.onPlaybackStarted(request())
        session.onStopped()

        assertEquals(RetryDecision.NoAction, session.onNetworkAvailable(isPlayerIdle = true))
    }

    @Test
    fun `onNetworkAvailable still retries after repeated failures`() {
        session.onPlaybackStarted(request())
        repeat(12) {
            session.onPlaybackError(playbackException(2000))
            session.onPlaybackStarted(request(), isRetry = true)
        }

        assertTrue(session.onNetworkAvailable(isPlayerIdle = true) is RetryDecision.RetryNow)
        assertFalse(session.isConnectionBroken)
    }

    @Test
    fun `retryable errors after an explicit stop do not schedule another retry`() {
        session.onPlaybackStarted(request())
        session.onStopped()

        assertEquals(RetryDecision.NoAction, session.onPlaybackError(playbackException(2000)))
        assertFalse(session.isPendingRetry)
    }
}
