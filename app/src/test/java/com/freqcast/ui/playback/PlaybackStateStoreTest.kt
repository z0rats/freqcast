package com.freqcast.ui.playback

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PlaybackStateStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = PlaybackStateStore(context)

    @Before
    @After
    fun wipe() {
        context
            .getSharedPreferences("playback_state", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `clear drops the in-progress station and keeps the last one`() {
        store.save(stationName = "Jazz FM", streamUrl = "https://example.com/jazz")

        store.clear()

        assertNull(store.restore())
        assertEquals("https://example.com/jazz", store.lastPlayed()?.streamUrl)
        assertEquals("Jazz FM", store.lastPlayed()?.stationName)
    }

    @Test
    fun `a later save replaces both records`() {
        store.save(stationName = "Jazz FM", streamUrl = "https://example.com/jazz")
        store.clear()
        store.save(stationName = "Rock FM", streamUrl = "https://example.com/rock")

        assertEquals("https://example.com/rock", store.restore()?.streamUrl)
        assertEquals("https://example.com/rock", store.lastPlayed()?.streamUrl)
    }

    @Test
    fun `clear copies an older in-progress record into last played`() {
        context
            .getSharedPreferences("playback_state", Context.MODE_PRIVATE)
            .edit()
            .putString("station_name", "Old FM")
            .putString("stream_url", "https://example.com/old")
            .commit()

        assertEquals("https://example.com/old", store.lastPlayed()?.streamUrl)

        store.clear()

        assertNull(store.restore())
        assertEquals("Old FM", store.lastPlayed()?.stationName)
        assertEquals("https://example.com/old", store.lastPlayed()?.streamUrl)
    }
}
