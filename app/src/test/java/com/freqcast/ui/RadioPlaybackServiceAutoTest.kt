package com.freqcast.ui

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.freqcast.data.AppDatabase
import com.freqcast.data.RadioStation
import com.freqcast.ui.playback.PlaybackStateStore
import com.freqcast.ui.playback.RadioBrowseTree
import com.freqcast.util.StationNavigator
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.ExecutionException

/**
 * Covers the Android Auto / Assistant browse tree end to end: the station list surfaces as
 * browsable media items in the DB's manual `sortOrder` order, and "tapping" one (the real user
 * scenario: [RadioPlaybackService.resolveBrowseTap] is what
 * `MediaLibrarySessionCallback.onAddMediaItems` calls when a browse-tree item is selected) actually
 * starts that station playing through the real player/session pipeline. Also covers
 * [RadioPlaybackService.switchToAdjacentStation] (the media notification's skip-next/skip-previous
 * buttons, wired through `TimeshiftSeekPlayer.seekToNext`/`seekToPrevious`) end to end against the
 * same seeded station list, since it's the same "resolve a station, start it playing" shape.
 *
 * Goes through [RadioPlaybackService.loadBrowsableStations]/[RadioPlaybackService.resolveBrowseTap]
 * directly rather than a full [androidx.media3.session.MediaBrowser] Binder round trip: media3's own
 * team tests that round trip with instrumentation, not Robolectric, which this project deliberately
 * doesn't have (see Testing in AGENTS.md) — these `internal` methods are the seam, same idea as
 * [RadioPlaybackService.isHlsUrl] just above them in the class.
 *
 * A single test method on purpose: [AppDatabase.getDatabase] caches its Room instance in a
 * companion-object singleton for the process lifetime (see `RadioStationRepository.create`), so a
 * second Robolectric service instance with its own fake files dir would collide with the first
 * call's cached database, same hazard `StationShareTest` documents for `FileProvider`.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RadioPlaybackServiceAutoTest {
    // MediaSession enforces a unique id per process; leaving it unreleased would collide with any
    // other test in the same JVM that also creates a RadioPlaybackService (e.g.
    // RadioPlaybackServiceConnectionErrorTest).
    private var service: RadioPlaybackService? = null

    @After
    fun tearDown() {
        service?.onDestroy()
    }

    @Test
    fun `browse tree lists stations in sortOrder and tapping one starts it playing`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dao = AppDatabase.getDatabase(context).radioStationDao()
        val service = Robolectric.buildService(RadioPlaybackService::class.java).create().get()
        this.service = service

        val browseItems =
            runBlocking {
                // AppDatabase.getDatabase caches its Room instance for the process lifetime (see the
                // class doc), so this clears out anything a previous test in the same JVM left behind.
                dao.getAllStations().forEach { dao.deleteStation(it.id) }
                dao.insertStation(
                    RadioStation(
                        name = "Classical FM",
                        streamUrl = "https://example.com/classical.m3u8",
                        sortOrder = 0,
                    ),
                )
                dao.insertStation(
                    RadioStation(name = "Jazz FM", streamUrl = "https://example.com/jazz.m3u8", sortOrder = 1),
                )
                dao.insertStation(
                    RadioStation(name = "Rock FM", streamUrl = "https://example.com/rock.m3u8", sortOrder = 2),
                )
                // Tap before onGetChildren: resolveBrowseTap must reload the empty browse cache.
                val accepted =
                    service.resolveBrowseTap(
                        listOf(MediaItem.Builder().setMediaId("https://example.com/jazz.m3u8").build()),
                    )
                assertEquals(listOf("https://example.com/jazz.m3u8"), accepted.map { it.mediaId })
                service.loadBrowsableStations()
            }

        // Same sortOrder ASC, id ASC ordering as the main station list (RadioStationDao.getAllStations()).
        assertEquals(
            listOf("Classical FM", "Jazz FM", "Rock FM"),
            browseItems.map { it.mediaMetadata.title.toString() },
        )
        assertEquals(
            listOf(
                "https://example.com/classical.m3u8",
                "https://example.com/jazz.m3u8",
                "https://example.com/rock.m3u8",
            ),
            browseItems.map { it.mediaId },
        )
        assertTrue(browseItems.all { it.mediaMetadata.isPlayable == true && it.mediaMetadata.isBrowsable == false })

        assertLibrarySessionCallback(service)

        val startedPlaying = service.playFromBrowseTree("https://example.com/jazz.m3u8")

        assertTrue(startedPlaying)
        assertEquals("Jazz FM", service.getCurrentStationName())
        assertEquals("https://example.com/jazz.m3u8", service.getPlayer()?.currentMediaItem?.mediaId)
        // The session still calls setMediaItems with that list; swallowing it must not end playback
        // (empty list / a plain URI item would: BUFFERING → ENDED, GitHub issue 33).
        val playingItem = browseItems[1]
        assertTrue(service.absorbControllerSetMediaItems(listOf(playingItem)))
        assertEquals("https://example.com/jazz.m3u8", service.getPlayer()?.currentMediaItem?.mediaId)
        assertTrue(service.getPlayer()?.playbackState != Player.STATE_ENDED)
        // Legacy Auto playFromMediaId builds a MediaItem with mediaId and no URI. Handing that
        // to ExoPlayer NPEs; absorb it and keep the HLS/timeshift source.
        val legacyTap =
            MediaItem.Builder().setMediaId("https://example.com/jazz.m3u8").build()
        assertTrue(legacyTap.localConfiguration == null)
        assertTrue(service.absorbControllerSetMediaItems(listOf(legacyTap)))
        assertEquals("https://example.com/jazz.m3u8", service.getPlayer()?.currentMediaItem?.mediaId)
        assertTrue(service.getPlayer()?.playbackState != Player.STATE_ENDED)

        // Tapping an unknown id (e.g. a stale browse-tree entry from before a station was deleted)
        // is a no-op: it must not disturb what's already playing.
        val unknown = MediaItem.Builder().setMediaId("https://not-a-real-station.example.com/stream").build()
        val unresolved = runBlocking { service.resolveBrowseTap(listOf(unknown)) }
        assertTrue(unresolved.isEmpty())
        assertFalse(service.playFromBrowseTree("https://not-a-real-station.example.com/stream"))
        assertTrue(service.absorbControllerSetMediaItems(listOf(unknown)))
        assertEquals("Jazz FM", service.getCurrentStationName())
        // A controller-supplied URI for that same unknown id must not replace the playing source.
        val rawUri =
            MediaItem
                .Builder()
                .setMediaId("https://not-a-real-station.example.com/stream")
                .setUri("https://not-a-real-station.example.com/stream")
                .build()
        assertTrue(rawUri.localConfiguration != null)
        assertTrue(service.absorbControllerSetMediaItems(listOf(rawUri)))
        assertEquals("https://example.com/jazz.m3u8", service.getPlayer()?.currentMediaItem?.mediaId)

        // Notification skip-next/skip-previous buttons (see TimeshiftSeekPlayer.seekToNext/
        // seekToPrevious) - switchToAdjacentStation fetches the station list via a suspend Room
        // query, a real dispatcher hop off serviceScope's Dispatchers.Main.immediate, so a single
        // idle() isn't reliable; poll with real Thread.sleep + shadowOf(Looper).idle() the same way
        // RadioPlaybackServiceTickerTest does for its own real-hop coroutine.
        service.switchToAdjacentStation(StationNavigator::next)
        awaitStationName(service, "Rock FM")

        service.switchToAdjacentStation(StationNavigator::previous)
        service.switchToAdjacentStation(StationNavigator::previous)
        awaitStationName(service, "Classical FM")

        assertPlaybackResumption(service)
    }

    private fun awaitStationName(
        service: RadioPlaybackService,
        expected: String,
        timeoutMs: Long = 2_000,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (service.getCurrentStationName() != expected && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(expected, service.getCurrentStationName())
    }

    /**
     * The real `MediaLibrarySession.Callback` media3 hands Android Auto / Assistant requests to -
     * root, children, item lookup, voice search - called directly with a test-only
     * [MediaSession.ControllerInfo] instead of over a Binder (see the class doc).
     */
    private fun assertLibrarySessionCallback(service: RadioPlaybackService) {
        val callback = service.librarySessionCallback
        val browser = gearheadBrowser()
        val session = service.onGetSession(browser)!!

        val root = callback.onGetLibraryRoot(session, browser, null).get().value!!
        assertEquals(RadioBrowseTree.ROOT_ID, root.mediaId)

        val children = awaitFuture(callback.onGetChildren(session, browser, RadioBrowseTree.ROOT_ID, 0, 100, null))
        assertEquals(
            listOf("Classical FM", "Jazz FM", "Rock FM"),
            children.value!!.map { it.mediaMetadata.title.toString() },
        )
        assertEquals(
            LibraryResult.RESULT_ERROR_BAD_VALUE,
            callback.onGetChildren(session, browser, "not-a-folder", 0, 100, null).get().resultCode,
        )

        assertEquals(
            RadioBrowseTree.ROOT_ID,
            callback
                .onGetItem(session, browser, RadioBrowseTree.ROOT_ID)
                .get()
                .value!!
                .mediaId,
        )
        assertEquals(
            "Rock FM",
            callback
                .onGetItem(
                    session,
                    browser,
                    "https://example.com/rock.m3u8",
                ).get()
                .value!!
                .mediaMetadata.title
                .toString(),
        )
        assertEquals(
            LibraryResult.RESULT_ERROR_BAD_VALUE,
            callback.onGetItem(session, browser, "https://gone.example/stream").get().resultCode,
        )

        assertEquals(
            LibraryResult.RESULT_SUCCESS,
            awaitFuture(callback.onSearch(session, browser, "jazz", null)).resultCode,
        )
        val found = awaitFuture(callback.onGetSearchResult(session, browser, "jazz", 0, 100, null))
        assertEquals(listOf("https://example.com/jazz.m3u8"), found.value!!.map { it.mediaId })

        // An id that isn't in the browse tree resolves to nothing (ADR-0075). Media3 treats an
        // empty list as "could not resolve", so a controller cannot supply its own stream URI.
        val unresolved =
            awaitFuture(
                callback.onAddMediaItems(
                    session,
                    browser,
                    mutableListOf(MediaItem.Builder().setMediaId("https://other.example/x").build()),
                ),
            )
        assertTrue(unresolved.isEmpty())
    }

    /**
     * System playback resumption (Android Auto's automatic play, a headset play key). Metadata-only
     * must not restart the stream. After an explicit stop the in-progress record is gone and the
     * last station still resumes. A URL that is no longer in the library does not start.
     */
    private fun assertPlaybackResumption(service: RadioPlaybackService) {
        val callback = service.librarySessionCallback
        val browser = gearheadBrowser()
        val session = service.onGetSession(browser)!!
        val classical = "https://example.com/classical.m3u8"
        val store = PlaybackStateStore(service)

        val metadata = awaitFuture(callback.onPlaybackResumption(session, browser, false))
        assertEquals(classical, metadata.mediaItems.single().mediaId)
        assertEquals(
            "Classical FM",
            metadata.mediaItems
                .single()
                .mediaMetadata.title
                .toString(),
        )
        assertEquals(classical, service.getPlayer()?.currentMediaItem?.mediaId)
        assertTrue(service.getPlayer()?.playWhenReady == true)

        service.stopPlayback()
        assertNull(store.restore())
        assertEquals(classical, store.lastPlayed()?.streamUrl)
        assertTrue(service.getPlayer()?.playWhenReady != true)

        val resumed = awaitFuture(callback.onPlaybackResumption(session, browser, true))
        assertEquals(classical, resumed.mediaItems.single().mediaId)
        assertEquals(classical, service.getPlayer()?.currentMediaItem?.mediaId)
        assertTrue(service.getPlayer()?.playWhenReady == true)
        assertTrue(service.absorbControllerSetMediaItems(resumed.mediaItems))
        assertEquals(classical, service.getPlayer()?.currentMediaItem?.mediaId)
        assertTrue(service.getPlayer()?.playbackState != Player.STATE_ENDED)

        store.save(stationName = "Gone FM", streamUrl = "https://gone.example/stream")
        store.clear()
        val metadataOnly = runCatching { awaitFuture(callback.onPlaybackResumption(session, browser, false)) }
        assertTrue(metadataOnly.exceptionOrNull() is ExecutionException)
        assertTrue(metadataOnly.exceptionOrNull()?.cause is UnsupportedOperationException)
        assertEquals(classical, service.getPlayer()?.currentMediaItem?.mediaId)

        val playback = runCatching { awaitFuture(callback.onPlaybackResumption(session, browser, true)) }
        assertTrue(playback.exceptionOrNull() is ExecutionException)
        assertTrue(playback.exceptionOrNull()?.cause is UnsupportedOperationException)
        assertTrue(service.getPlayer()?.currentMediaItem == null)
    }

    private fun gearheadBrowser(): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            "com.google.android.projection.gearhead",
            0,
            0,
            0,
            0,
            false,
            Bundle.EMPTY,
            false,
        )

    /** `serviceScope.future` futures complete on the main looper after a real Room hop - idle it while waiting. */
    private fun <T> awaitFuture(
        future: ListenableFuture<T>,
        timeoutMs: Long = 2_000,
    ): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!future.isDone && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        return future.get()
    }
}
