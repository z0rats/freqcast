package com.freqcast.ui

import androidx.room.Room
import com.freqcast.data.AppDatabase
import com.freqcast.data.CuratedStations
import com.freqcast.data.RadioStationRepository
import com.freqcast.data.UpdateChecker
import com.freqcast.ui.playback.SettingsStore
import com.freqcast.ui.playback.TimeshiftBufferSize
import com.freqcast.ui.theme.ThemeMode
import com.freqcast.ui.theme.ThemePaletteId
import com.freqcast.ui.theme.ThemePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettingsViewModelTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: RadioStationRepository
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        SettingsStore(RuntimeEnvironment.getApplication()).showMiniPlayer = true
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
                .allowMainThreadQueries()
                .setQueryExecutor { it.run() }
                .setTransactionExecutor { it.run() }
                .build()
        repository = RadioStationRepository(database.radioStationDao())
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        database.close()
        server.shutdown()
        Dispatchers.resetMain()
        SettingsStore(RuntimeEnvironment.getApplication()).apply {
            themePaletteKey = ThemePaletteId.Amber.storageKey
            themeModeKey = ThemeMode.Dark.storageKey
            showMiniPlayer = true
        }
        ThemePreferences.resetForTests()
    }

    private fun createViewModel(
        scheduler: TestCoroutineScheduler,
        currentVersion: String = "3.4.3",
        settingsStore: SettingsStore = SettingsStore(RuntimeEnvironment.getApplication()),
        checkForUpdates: Boolean = true,
    ): SettingsViewModel {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        return SettingsViewModel(
            repository,
            settingsStore,
            currentVersion,
            UpdateChecker(releaseUrl = server.url("/").toString()),
            checkForUpdates,
        )
    }

    private suspend fun TestScope.awaitTrue(
        timeoutMs: Long = 5000L,
        poll: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!poll()) {
                advanceUntilIdle()
            }
        }
    }

    @Test
    fun `uiState exposes the current app version immediately`() =
        runTest {
            val viewModel = createViewModel(testScheduler, currentVersion = "3.4.3")
            assertEquals("3.4.3", viewModel.uiState.value.currentVersion)
        }

    @Test
    fun `a newer GitHub release marks an update as available`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """{"tag_name": "v3.5.0", "html_url": "https://github.com/z0rats/freqcast/releases/tag/v3.5.0"}""",
                ),
            )
            val viewModel = createViewModel(testScheduler, currentVersion = "3.4.3")

            awaitTrue { viewModel.uiState.value.updateStatus != UpdateStatus.UNKNOWN }

            assertEquals(UpdateStatus.AVAILABLE, viewModel.uiState.value.updateStatus)
            assertEquals("https://github.com/z0rats/freqcast/releases/tag/v3.5.0", viewModel.uiState.value.updateUrl)
        }

    @Test
    fun `an up-to-date GitHub release reports UP_TO_DATE with no update url`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """{"tag_name": "v3.4.3", "html_url": "https://github.com/z0rats/freqcast/releases/tag/v3.4.3"}""",
                ),
            )
            val viewModel = createViewModel(testScheduler, currentVersion = "3.4.3")

            awaitTrue { viewModel.uiState.value.updateStatus != UpdateStatus.UNKNOWN }

            assertEquals(UpdateStatus.UP_TO_DATE, viewModel.uiState.value.updateStatus)
            assertNull(viewModel.uiState.value.updateUrl)
        }

    @Test
    fun `no update request is made when checkForUpdates is false`() =
        runTest {
            val viewModel = createViewModel(testScheduler, checkForUpdates = false)

            advanceUntilIdle()

            assertEquals(0, server.requestCount)
            assertEquals(UpdateStatus.UNKNOWN, viewModel.uiState.value.updateStatus)
        }

    @Test
    fun `a failed update check leaves updateStatus UNKNOWN`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(500))
            val viewModel = createViewModel(testScheduler, currentVersion = "3.4.3")

            advanceUntilIdle()

            assertEquals(UpdateStatus.UNKNOWN, viewModel.uiState.value.updateStatus)
            assertNull(viewModel.uiState.value.updateUrl)
        }

    @Test
    fun `setWarnOnMeteredConnection updates uiState and persists to SettingsStore`() =
        runTest {
            val viewModel = createViewModel(testScheduler)

            viewModel.setWarnOnMeteredConnection(true)

            assertEquals(true, viewModel.uiState.value.warnOnMeteredConnection)
            val persisted = SettingsStore(RuntimeEnvironment.getApplication())
            assertEquals(true, persisted.warnOnMeteredConnection)
        }

    @Test
    fun `setShowMiniPlayer updates uiState and persists to SettingsStore`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            assertTrue(viewModel.uiState.value.showMiniPlayer)

            viewModel.setShowMiniPlayer(false)

            assertEquals(false, viewModel.uiState.value.showMiniPlayer)
            assertEquals(false, SettingsStore(RuntimeEnvironment.getApplication()).showMiniPlayer)
        }

    @Test
    fun `setThemePalette persists the id and publishes it`() =
        runTest {
            val viewModel = createViewModel(testScheduler)

            viewModel.setThemePalette(ThemePaletteId.Rose)

            assertEquals(ThemePaletteId.Rose, viewModel.uiState.value.themePalette)
            assertEquals("rose", SettingsStore(RuntimeEnvironment.getApplication()).themePaletteKey)
            assertEquals(ThemePaletteId.Rose, ThemePreferences.preference.value.palette)
        }

    @Test
    fun `setTimeshiftBufferSizeMb updates uiState and persists to SettingsStore`() =
        runTest {
            val viewModel = createViewModel(testScheduler)

            viewModel.setTimeshiftBufferSizeMb(TimeshiftBufferSize.LARGE.mb)

            assertEquals(TimeshiftBufferSize.LARGE.mb, viewModel.uiState.value.timeshiftBufferSizeMb)
            val persisted = SettingsStore(RuntimeEnvironment.getApplication())
            assertEquals(TimeshiftBufferSize.LARGE.mb, persisted.timeshiftBufferSizeMb)
        }

    @Test
    fun `restoreCuratedStations inserts the full pack into an empty library`() =
        runTest {
            val viewModel = createViewModel(testScheduler)

            val restored = viewModel.restoreCuratedStations(RuntimeEnvironment.getApplication())

            assertEquals(CuratedStations.pack.size, restored)
            val stations = database.radioStationDao().getAllStations()
            assertEquals(CuratedStations.pack.map { it.name }.toSet(), stations.map { it.name }.toSet())
            assertTrue(stations.all { it.isCurated })
        }

    @Test
    fun `restoreCuratedStations only re-inserts stations the user deleted, skipping ones still present`() =
        runTest {
            val viewModel = createViewModel(testScheduler)
            val keptStation = CuratedStations.pack.first()
            database.radioStationDao().insertStation(keptStation)

            val restored = viewModel.restoreCuratedStations(RuntimeEnvironment.getApplication())

            assertEquals(CuratedStations.pack.size - 1, restored)
            val stations = database.radioStationDao().getAllStations()
            assertEquals(CuratedStations.pack.size, stations.size)
            assertEquals(1, stations.count { it.name == keptStation.name })
        }

    @Test
    fun `export then import through the view model round-trips into an empty database`() =
        runTest {
            val viewModel = createViewModel(testScheduler, checkForUpdates = false)
            assertNull("nothing to export yet", viewModel.exportStationsJson())

            repository.insertStation(
                com.freqcast.data.RadioStation(name = "Jazz FM", streamUrl = "https://jazz.example/s"),
            )
            val json = viewModel.exportStationsJson()!!
            database.radioStationDao().getAllStations().forEach { database.radioStationDao().deleteStation(it.id) }

            val result = viewModel.importStations(RuntimeEnvironment.getApplication(), json)

            assertEquals(1, result.imported)
            assertEquals(listOf("Jazz FM"), database.radioStationDao().getAllStations().map { it.name })
        }

    @Test
    fun `factory builds a view model with update checks disabled`() {
        Dispatchers.setMain(StandardTestDispatcher())
        val factory =
            SettingsViewModel.provideFactory(
                repository,
                SettingsStore(RuntimeEnvironment.getApplication()),
                currentVersion = "1.2.3",
                checkForUpdates = false,
            )
        val viewModel =
            factory.create(SettingsViewModel::class.java, androidx.lifecycle.viewmodel.MutableCreationExtras())
        assertEquals("1.2.3", viewModel.uiState.value.currentVersion)
        assertEquals(0, server.requestCount)
    }
}
