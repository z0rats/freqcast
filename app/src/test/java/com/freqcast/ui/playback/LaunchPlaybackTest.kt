package com.freqcast.ui.playback

import android.app.NotificationManager
import com.freqcast.data.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPlaybackTest {
    private val jazz = station(id = 1, name = "Jazz FM", url = "https://example.com/jazz")
    private val rock = station(id = 2, name = "Rock FM", url = "https://example.com/rock")
    private val stations = listOf(jazz, rock)

    @Test
    fun `off never resolves a station`() {
        val preference = LaunchPlaybackPreference(LaunchPlaybackMode.OFF, stationId = jazz.id)

        assertNull(resolveLaunchStation(preference, stations, lastStreamUrl = jazz.streamUrl))
    }

    @Test
    fun `last resolves the matching url and nothing else`() {
        val preference = LaunchPlaybackPreference(LaunchPlaybackMode.LAST)

        assertEquals(jazz, resolveLaunchStation(preference, stations, jazz.streamUrl))
        assertNull(resolveLaunchStation(preference, stations, lastStreamUrl = null))
        assertNull(resolveLaunchStation(preference, stations, "https://gone.example/stream"))
    }

    @Test
    fun `a pinned station resolves by id and a deleted id resolves to nothing`() {
        val preference = LaunchPlaybackPreference(LaunchPlaybackMode.STATION, rock.id)

        assertEquals(rock, resolveLaunchStation(preference, stations, lastStreamUrl = jazz.streamUrl))
        assertNull(
            resolveLaunchStation(
                LaunchPlaybackPreference(LaunchPlaybackMode.STATION, stationId = 99),
                stations,
                jazz.streamUrl,
            ),
        )
        assertNull(
            resolveLaunchStation(
                LaunchPlaybackPreference(LaunchPlaybackMode.STATION, stationId = null),
                stations,
                jazz.streamUrl,
            ),
        )
    }

    @Test
    fun `a stopped player with a leftover item is still idle`() {
        assertTrue(shouldStartLaunchPlayback(isPlaying = false, isBuffering = false, isRetryPending = false))
        assertFalse(shouldStartLaunchPlayback(isPlaying = true, isBuffering = false, isRetryPending = false))
        assertFalse(shouldStartLaunchPlayback(isPlaying = false, isBuffering = true, isRetryPending = false))
        assertFalse(shouldStartLaunchPlayback(isPlaying = false, isBuffering = false, isRetryPending = true))
    }

    @Test
    fun `a process remembers that it already attempted launch`() {
        LaunchPlaybackGate.resetForTests()

        assertFalse(LaunchPlaybackGate.hasAttempted())
        LaunchPlaybackGate.markAttempted()
        assertTrue(LaunchPlaybackGate.hasAttempted())

        LaunchPlaybackGate.resetForTests()
    }

    @Test
    fun `silent ringer and media-blocking do not disturb suppress launch`() {
        assertFalse(
            suppressesLaunchPlayback(
                ringerSilent = false,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
                priorityAllowsMedia = true,
            ),
        )
        assertTrue(
            suppressesLaunchPlayback(
                ringerSilent = true,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
                priorityAllowsMedia = true,
            ),
        )
        assertTrue(
            suppressesLaunchPlayback(
                ringerSilent = false,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE,
                priorityAllowsMedia = true,
            ),
        )
        assertTrue(
            suppressesLaunchPlayback(
                ringerSilent = false,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALARMS,
                priorityAllowsMedia = true,
            ),
        )
        assertTrue(
            suppressesLaunchPlayback(
                ringerSilent = false,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                priorityAllowsMedia = false,
            ),
        )
        assertFalse(
            suppressesLaunchPlayback(
                ringerSilent = false,
                interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                priorityAllowsMedia = true,
            ),
        )
    }

    private fun station(
        id: Long,
        name: String,
        url: String,
    ) = RadioStation(id = id, name = name, streamUrl = url)
}
