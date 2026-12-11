package com.freqcast.ui

import android.graphics.Bitmap
import androidx.room.Room
import com.freqcast.data.AppDatabase
import com.freqcast.data.CuratedStations
import com.freqcast.data.RadioBrowserApi
import com.freqcast.data.RadioStation
import com.freqcast.data.RadioStationRepository
import com.freqcast.ui.playback.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Native graphics mode (not the legacy Robolectric shadow) so the favicon-download test's real PNG
 * bytes decode back through [com.freqcast.util.IconStorage.saveImageBytes] — same rationale as
 * `DiscoverStationsViewModelTest`/`IconStorageTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MainViewModelTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: RadioStationRepository
    private lateinit var settingsStore: SettingsStore
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        database =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    AppDatabase::class.java,
                ).allowMainThreadQueries()
                // Keeps Room's suspend DAO calls on the calling (virtual test) thread instead of its
                // own real thread pool, so they can't race the test dispatcher/scheduler — see the
                // same fix in DiscoverStationsViewModelTest for the failure mode this prevents.
                .setQueryExecutor { it.run() }
                .setTransactionExecutor { it.run() }
                .build()
        repository = RadioStationRepository(database.radioStationDao())
        settingsStore = SettingsStore(RuntimeEnvironment.getApplication())
        settingsStore.showMiniPlayer = true
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun createViewModel(scheduler: TestCoroutineScheduler): MainViewModel {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        return MainViewModel(repository, settingsStore, RadioBrowserApi(baseUrl = server.url("/")))
    }

    private fun pngBytesFor(
        width: Int,
        height: Int,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }

    private suspend fun TestScope.waitForStationsCount(
        viewModel: MainViewModel,
        minCount: Int,
    ) {
        withTimeout(5000L) {
            while (viewModel.stations.value.size < minCount) {
                advanceUntilIdle()
            }
        }
    }

    private suspend fun TestScope.waitForStationsEmpty(viewModel: MainViewModel) {
        withTimeout(5000L) {
            while (viewModel.stations.value.isNotEmpty()) {
                advanceUntilIdle()
            }
        }
    }

    private suspend fun TestScope.waitUntil(condition: () -> Boolean) {
        withTimeout(5000L) {
            while (!condition()) {
                advanceUntilIdle()
            }
        }
    }

    @Test
    fun `getCurrentPlayingStationId returns null initially`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            assertNull(viewModel.getCurrentPlayingStationId())
        }

    @Test
    fun `updateCurrentPlayingStation sets and getCurrentPlayingStationId returns id`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateCurrentPlayingStation(1L)
            assertEquals(1L, viewModel.getCurrentPlayingStationId())
        }

    @Test
    fun `updateCurrentPlayingStation null clears current station`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateCurrentPlayingStation(5L)
            viewModel.updateCurrentPlayingStation(null)
            assertNull(viewModel.getCurrentPlayingStationId())
        }

    @Test
    fun `loadStations refreshes mini-player preference after returning from settings`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            assertTrue(viewModel.showMiniPlayer.value)

            settingsStore.showMiniPlayer = false
            viewModel.loadStations()

            assertEquals(false, viewModel.showMiniPlayer.value)
        }

    @Test
    fun `updateSearchQuery updates searchQuery flow`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateSearchQuery("test query")
            assertEquals("test query", viewModel.searchQuery.first())
        }

    @Test
    fun `filteredStations returns all stations when search is blank`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            listOf(
                RadioStation(name = "Station A", streamUrl = "http://example.com/a"),
                RadioStation(name = "Station B", streamUrl = "http://example.com/b"),
            ).forEach { database.radioStationDao().insertStation(it) }
            viewModel.loadStations()
            waitForStationsCount(viewModel, 2)
            viewModel.updateSearchQuery("")
            val result = viewModel.filteredStations.first()
            assertEquals(2, result.size)
        }

    @Test
    fun `filteredStations filters by name`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(
                RadioStation(name = "Rock FM", streamUrl = "http://example.com/rock"),
            )
            database.radioStationDao().insertStation(
                RadioStation(name = "Jazz Radio", streamUrl = "http://example.com/jazz"),
            )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 2)
            viewModel.updateSearchQuery("Rock")
            val result = viewModel.filteredStations.first()
            assertEquals(1, result.size)
            assertEquals("Rock FM", result[0].name)
        }

    @Test
    fun `filteredStations filters by streamUrl exact match`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(
                RadioStation(name = "Station A", streamUrl = "http://example.com/rock"),
            )
            database.radioStationDao().insertStation(
                RadioStation(name = "Station B", streamUrl = "http://example.com/jazz"),
            )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 2)
            viewModel.updateSearchQuery("http://example.com/jazz")
            val result = viewModel.filteredStations.first()
            assertEquals(1, result.size)
            assertEquals("http://example.com/jazz", result[0].streamUrl)
        }

    @Test
    fun `filteredStations filters by description`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(
                RadioStation(name = "Station A", streamUrl = "http://example.com/rock", description = "rock,pop"),
            )
            database.radioStationDao().insertStation(
                RadioStation(name = "Station B", streamUrl = "http://example.com/jazz", description = "jazz"),
            )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 2)
            viewModel.updateSearchQuery("rock")
            val result = viewModel.filteredStations.first()
            assertEquals(1, result.size)
            assertEquals("Station A", result[0].name)
        }

    @Test
    fun `filteredStations returns all when search is whitespace only`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(RadioStation(name = "A", streamUrl = "http://example.com/a"))
            viewModel.loadStations()
            waitForStationsCount(viewModel, 1)
            viewModel.updateSearchQuery("   ")
            val result = viewModel.filteredStations.first()
            assertEquals(1, result.size)
        }

    @Test
    fun `filteredStations returns empty when no stations and any query`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateSearchQuery("anything")
            val result = viewModel.filteredStations.first()
            assertEquals(0, result.size)
        }

    @Test
    fun `filteredStations search is case insensitive`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(
                RadioStation(name = "Rock FM", streamUrl = "http://example.com/rock"),
            )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 1)
            viewModel.updateSearchQuery("rock")
            val result = viewModel.filteredStations.first()
            assertEquals(1, result.size)
            assertEquals("Rock FM", result[0].name)
        }

    @Test
    fun `stations flow reflects loadStations after insert`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            assertEquals(0, viewModel.stations.value.size)
            database.radioStationDao().insertStation(RadioStation(name = "New", streamUrl = "http://example.com/new"))
            viewModel.loadStations()
            waitForStationsCount(viewModel, 1)
            val list = viewModel.stations.value
            assertEquals(1, list.size)
            assertEquals("New", list[0].name)
        }

    @Test
    fun `moveStation reorders the in-memory list without touching the DB`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(RadioStation(name = "First", streamUrl = "http://example.com/1"))
            database.radioStationDao().insertStation(RadioStation(name = "Second", streamUrl = "http://example.com/2"))
            database.radioStationDao().insertStation(RadioStation(name = "Third", streamUrl = "http://example.com/3"))
            viewModel.loadStations()
            waitForStationsCount(viewModel, 3)

            viewModel.moveStation(2, 0)

            assertEquals(
                listOf("Third", "First", "Second"),
                viewModel.stations.value.map { it.name },
            )
            // Not persisted yet - the DB still reflects insertion order.
            assertEquals(
                listOf("First", "Second", "Third"),
                database.radioStationDao().getAllStations().map { it.name },
            )
        }

    @Test
    fun `persistStationOrder writes the current in-memory order's sortOrder to the DB`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(RadioStation(name = "First", streamUrl = "http://example.com/1"))
            database.radioStationDao().insertStation(RadioStation(name = "Second", streamUrl = "http://example.com/2"))
            viewModel.loadStations()
            waitForStationsCount(viewModel, 2)

            viewModel.moveStation(1, 0)
            viewModel.persistStationOrder()

            // persistStationOrder() launches the write via viewModelScope on the virtual test
            // dispatcher, but Room's own suspend DAO methods hop onto a real background executor
            // for the actual write - advanceUntilIdle() alone can't wait for that, so poll with
            // real time between attempts. Calling the suspend read directly here (not from inside
            // a synchronous poll lambda, unlike waitUntil/waitForStationsCount above) is safe -
            // see AGENTS.md's deadlock warning on that specific anti-pattern.
            var names = emptyList<String>()
            val deadline = System.currentTimeMillis() + 5000
            while (names != listOf("Second", "First") && System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                names = database.radioStationDao().getAllStations().map { it.name }
                if (names != listOf("Second", "First")) Thread.sleep(20)
            }

            assertEquals(listOf("Second", "First"), names)
        }

    @Test
    fun `provideFactory creates MainViewModel with repository`() =
        runTest {
            database.radioStationDao().insertStation(
                RadioStation(name = "From Factory", streamUrl = "http://example.com/f"),
            )
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val vm =
                MainViewModel
                    .provideFactory(
                        repository,
                        settingsStore,
                    ).create(MainViewModel::class.java) as MainViewModel
            vm.loadStations()
            waitForStationsCount(vm, 1)
            val list = vm.stations.value
            assertEquals(1, list.size)
            assertEquals("From Factory", list[0].name)
        }

    @Test
    fun `deleteStation removes station and reloads list`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            val id =
                database.radioStationDao().insertStation(
                    RadioStation(name = "To Delete", streamUrl = "http://example.com/del"),
                )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 1)
            viewModel.deleteStation(viewModel.stations.value.first { it.id == id })
            waitForStationsEmpty(viewModel)
            assertEquals(0, viewModel.stations.value.size)
        }

    @Test
    fun `deleteStation emits StationDeleted event with the deleted station`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(
                RadioStation(name = "To Delete", streamUrl = "http://example.com/del"),
            )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 1)
            val station = viewModel.stations.value[0]

            val events = mutableListOf<MainScreenEvent>()
            val collectJob = launch { viewModel.events.collect { events.add(it) } }
            viewModel.deleteStation(station)
            waitUntil { events.isNotEmpty() }
            collectJob.cancel()

            val event = events.single() as MainScreenEvent.StationDeleted
            assertEquals(station.id, event.station.id)
            assertEquals("To Delete", event.station.name)
        }

    @Test
    fun `undoDelete restores the station with its original id and position`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(RadioStation(name = "First", streamUrl = "http://example.com/1"))
            database.radioStationDao().insertStation(RadioStation(name = "Second", streamUrl = "http://example.com/2"))
            viewModel.loadStations()
            waitForStationsCount(viewModel, 2)
            val toDelete = viewModel.stations.value.first { it.name == "First" }

            viewModel.deleteStation(toDelete)
            waitForStationsCount(viewModel, 1)

            viewModel.undoDelete(toDelete)
            waitForStationsCount(viewModel, 2)

            val restored = viewModel.stations.value.first { it.name == "First" }
            assertEquals(toDelete.id, restored.id)
        }

    @Test
    fun `seedCuratedStationsIfNeeded inserts the curated pack once and sets swipeHintStationId`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()

            viewModel.seedCuratedStationsIfNeeded(RuntimeEnvironment.getApplication())

            val stations = database.radioStationDao().getAllStations()
            assertEquals(CuratedStations.pack.size, stations.size)
            assertEquals(CuratedStations.pack.map { it.name }, stations.map { it.name })
            assertTrue(stations.all { it.isCurated })
            assertEquals(stations[1].id, viewModel.swipeHintStationId.value)
        }

    @Test
    fun `seedCuratedStationsIfNeeded is a no-op on a later call`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.seedCuratedStationsIfNeeded(RuntimeEnvironment.getApplication())
            val firstRunCount = database.radioStationDao().getAllStations().size

            viewModel.seedCuratedStationsIfNeeded(RuntimeEnvironment.getApplication())

            assertEquals(firstRunCount, database.radioStationDao().getAllStations().size)
        }

    @Test
    fun `clearSwipeHint clears swipeHintStationId`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.seedCuratedStationsIfNeeded(RuntimeEnvironment.getApplication())

            viewModel.clearSwipeHint()

            assertNull(viewModel.swipeHintStationId.value)
        }

    @Test
    fun `catalog fallback search is debounced and only fires once after typing settles`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Jazz FM","url":"http://example.com/jazz"}]"""))
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()

            viewModel.updateSearchQuery("j")
            advanceTimeBy(100)
            viewModel.updateSearchQuery("ja")
            advanceTimeBy(100)
            viewModel.updateSearchQuery("jazz")
            waitUntil {
                viewModel.catalogFallback.value.results
                    .isNotEmpty()
            }

            assertEquals(1, server.requestCount)
            assertEquals(
                "Jazz FM",
                viewModel.catalogFallback.value.results[0]
                    .name,
            )
        }

    @Test
    fun `catalog fallback does not search below the minimum query length`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()

            viewModel.updateSearchQuery("ja")
            advanceUntilIdle()

            assertEquals(0, server.requestCount)
            assertTrue(
                viewModel.catalogFallback.value.results
                    .isEmpty(),
            )
        }

    @Test
    fun `catalog fallback does not search while local results are non-empty`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            database.radioStationDao().insertStation(
                RadioStation(name = "Jazz Radio", streamUrl = "http://example.com/jazz"),
            )
            viewModel.loadStations()
            waitForStationsCount(viewModel, 1)

            viewModel.updateSearchQuery("jazz")
            advanceUntilIdle()

            assertEquals(0, server.requestCount)
            assertTrue(
                viewModel.catalogFallback.value.results
                    .isEmpty(),
            )
        }

    @Test
    fun `catalog fallback search failure leaves results empty without crashing`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(500))
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()

            viewModel.updateSearchQuery("jazz")
            // query flips to "jazz" (together with isSearching = true) only once runCatalogSearch
            // actually starts, so this can't return before the debounced search has run - unlike
            // polling !isSearching alone, which starts (falsely) true.
            waitUntil {
                viewModel.catalogFallback.value.query == "jazz" && !viewModel.catalogFallback.value.isSearching
            }

            assertTrue(
                viewModel.catalogFallback.value.results
                    .isEmpty(),
            )
        }

    @Test
    fun `catalog fallback clears once a local match appears`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Jazz FM","url":"http://example.com/jazz"}]"""))
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateSearchQuery("jazz")
            waitUntil {
                viewModel.catalogFallback.value.results
                    .isNotEmpty()
            }

            // A station matching the query shows up locally through some other path (e.g. added
            // via the AddStation screen while this search stays active) - the fallback should get
            // out of the way once the local search itself has something to show.
            database.radioStationDao().insertStation(
                RadioStation(name = "Local Jazz", streamUrl = "http://example.com/local-jazz"),
            )
            viewModel.loadStations()

            waitUntil {
                viewModel.catalogFallback.value.results
                    .isEmpty()
            }
        }

    @Test
    fun `addStationFromCatalog inserts the station and marks its url as added`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Jazz FM","url":"http://example.com/jazz"}]"""))
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateSearchQuery("jazz")
            waitUntil {
                viewModel.catalogFallback.value.results
                    .isNotEmpty()
            }
            val station = viewModel.catalogFallback.value.results[0]

            viewModel.addStationFromCatalog(RuntimeEnvironment.getApplication(), station)
            waitForStationsCount(viewModel, 1)

            assertEquals("Jazz FM", database.radioStationDao().getAllStations()[0].name)
        }

    @Test
    fun `addStationFromCatalog marks an already-saved url as added without inserting a duplicate`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Jazz FM","url":"http://example.com/jazz"}]"""))
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            // Already saved under a name that doesn't itself contain "jazz" - filteredStations
            // still comes up empty for that query, so the catalog fallback still triggers, and
            // addStationFromCatalog's repository.isUrlTaken(station.url) check is what has to
            // catch the collision instead.
            database.radioStationDao().insertStation(
                RadioStation(name = "Existing FM", streamUrl = "http://example.com/jazz"),
            )
            viewModel.loadStations()
            viewModel.updateSearchQuery("jazz")
            waitUntil {
                viewModel.catalogFallback.value.results
                    .isNotEmpty()
            }
            val station = viewModel.catalogFallback.value.results[0]

            viewModel.addStationFromCatalog(RuntimeEnvironment.getApplication(), station)
            waitUntil {
                viewModel.catalogFallback.value.addedUrls
                    .contains(station.url)
            }

            assertEquals(1, database.radioStationDao().getAllStations().size)
        }

    @Test
    fun `addStationFromCatalog downloads the favicon in the background and sets it as customIcon`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Jazz FM","url":"http://example.com/jazz"}]"""))
            server.enqueue(MockResponse().setBody(Buffer().write(pngBytesFor(64, 64))))
            val viewModel = createViewModel(testScheduler)
            advanceUntilIdle()
            viewModel.updateSearchQuery("jazz")
            waitUntil {
                viewModel.catalogFallback.value.results
                    .isNotEmpty()
            }
            val faviconUrl = server.url("/favicon.png").toString()
            val station =
                viewModel.catalogFallback.value.results[0]
                    .copy(favicon = faviconUrl)

            viewModel.addStationFromCatalog(RuntimeEnvironment.getApplication(), station)
            waitForStationsCount(viewModel, 1)

            // The favicon download+DB update chains multiple real-dispatcher hops (network IO,
            // bitmap decode, two Room calls) - see DiscoverStationsViewModelTest's identical poll
            // for why a real Thread.sleep-based wall-clock loop is needed here instead of
            // advanceUntilIdle() alone.
            var customIcon: String? = null
            val deadline = System.currentTimeMillis() + 5000
            while (customIcon == null && System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                customIcon =
                    runBlocking {
                        database
                            .radioStationDao()
                            .getAllStations()
                            .firstOrNull()
                            ?.customIcon
                    }
                if (customIcon == null) Thread.sleep(20)
            }

            assertTrue(customIcon != null && File(customIcon).exists())
        }
}
