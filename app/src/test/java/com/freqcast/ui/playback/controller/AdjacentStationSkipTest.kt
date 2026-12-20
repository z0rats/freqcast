package com.freqcast.ui.playback.controller

import com.freqcast.data.RadioStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjacentStationSkipTest {
    private val jazz = RadioStation(name = "Jazz FM", streamUrl = "https://jazz")
    private val rock = RadioStation(name = "Rock FM", streamUrl = "https://rock")

    @Test
    fun `a bound controller skip walks forward`() {
        val controller = FakePlaybackController()
        controller.skipStations = listOf(jazz, rock)
        var networkErrors = 0

        skipAdjacentStation(
            controller = controller,
            fromStreamUrl = jazz.streamUrl,
            forward = true,
            networkAvailable = true,
            onNetworkUnavailable = { networkErrors++ },
        )

        assertEquals(1, controller.skipNextCallCount)
        assertEquals(rock.streamUrl, controller.playbackSnapshot.value.currentMediaId)
        assertEquals(0, networkErrors)
    }

    @Test
    fun `a bound controller reports its own missing network`() {
        val controller = FakePlaybackController(isNetworkAvailable = false)
        controller.skipStations = listOf(jazz, rock)
        var networkErrors = 0

        skipAdjacentStation(
            controller = controller,
            fromStreamUrl = jazz.streamUrl,
            forward = true,
            networkAvailable = true,
            onNetworkUnavailable = { networkErrors++ },
        )

        assertEquals(1, controller.skipNextCallCount)
        assertEquals(1, networkErrors)
        assertNull(controller.playbackSnapshot.value.currentMediaId)
    }

    @Test
    fun `an unbound skip without network starts nothing`() {
        val started = mutableListOf<RadioStation>()
        var networkErrors = 0

        skipAdjacentStation(
            controller = null,
            fromStreamUrl = jazz.streamUrl,
            forward = true,
            networkAvailable = false,
            stations = listOf(jazz, rock),
            onNetworkUnavailable = { networkErrors++ },
            onUnboundTarget = { started += it },
        )

        assertTrue(started.isEmpty())
        assertEquals(1, networkErrors)
    }

    @Test
    fun `an unbound skip hands the wrapped neighbor to the caller`() {
        val started = mutableListOf<RadioStation>()

        skipAdjacentStation(
            controller = null,
            fromStreamUrl = rock.streamUrl,
            forward = true,
            networkAvailable = true,
            stations = listOf(jazz, rock),
            onNetworkUnavailable = {},
            onUnboundTarget = { started += it },
        )

        assertEquals(listOf(jazz), started)
    }

    @Test
    fun `an unbound skip with one station starts nothing`() {
        val started = mutableListOf<RadioStation>()

        skipAdjacentStation(
            controller = null,
            fromStreamUrl = jazz.streamUrl,
            forward = true,
            networkAvailable = true,
            stations = listOf(jazz),
            onNetworkUnavailable = {},
            onUnboundTarget = { started += it },
        )

        assertTrue(started.isEmpty())
    }
}
