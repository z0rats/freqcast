package com.freqcast.ui.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackAllowlistTest {
    @Test
    fun `a library url is allowed`() {
        assertTrue(allowsPlaybackUrl("https://jazz", listOf("https://jazz"), emptyList(), emptyList()))
    }

    @Test
    fun `an alarm url is allowed after the station row is gone`() {
        assertTrue(
            allowsPlaybackUrl(
                "https://alarm",
                emptyList(),
                listOf("https://alarm"),
                emptyList(),
            ),
        )
    }

    @Test
    fun `a url the player or the widget already remembers is allowed`() {
        assertTrue(
            allowsPlaybackUrl(
                "https://last",
                emptyList(),
                listOf(null),
                listOf(null, "https://last"),
            ),
        )
    }

    @Test
    fun `any other url is refused`() {
        assertFalse(
            allowsPlaybackUrl(
                "https://other",
                listOf("https://jazz"),
                listOf("https://alarm"),
                listOf("https://last"),
            ),
        )
    }
}
