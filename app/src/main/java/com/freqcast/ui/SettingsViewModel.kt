package com.freqcast.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.freqcast.data.CuratedStations
import com.freqcast.data.ImportResult
import com.freqcast.data.RadioStation
import com.freqcast.data.RadioStationRepository
import com.freqcast.data.StationBackupIO
import com.freqcast.data.UpdateChecker
import com.freqcast.data.isNewerVersion
import com.freqcast.ui.playback.LaunchPlaybackMode
import com.freqcast.ui.playback.SettingsStore
import com.freqcast.ui.playback.TimeshiftBufferSize
import com.freqcast.ui.theme.ThemeMode
import com.freqcast.ui.theme.ThemePaletteId
import com.freqcast.ui.theme.ThemePreference
import com.freqcast.ui.theme.ThemePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class UpdateStatus { UNKNOWN, UP_TO_DATE, AVAILABLE }

data class SettingsUiState(
    val currentVersion: String = "",
    val updateStatus: UpdateStatus = UpdateStatus.UNKNOWN,
    val updateUrl: String? = null,
    val warnOnMeteredConnection: Boolean = false,
    val animateStationLayout: Boolean = true,
    val showMiniPlayer: Boolean = true,
    val launchPlaybackMode: LaunchPlaybackMode = LaunchPlaybackMode.OFF,
    val launchStationId: Long? = null,
    val launchStationName: String? = null,
    val launchStations: List<RadioStation> = emptyList(),
    val launchStationsLoaded: Boolean = false,
    val timeshiftBufferSizeMb: Int = TimeshiftBufferSize.DEFAULT_MB,
    val themePalette: ThemePaletteId = ThemePaletteId.Amber,
)

class SettingsViewModel(
    private val repository: RadioStationRepository,
    private val settingsStore: SettingsStore,
    currentVersion: String,
    private val updateChecker: UpdateChecker = UpdateChecker(),
    checkForUpdates: Boolean = true,
) : ViewModel() {
    private val _uiState =
        MutableStateFlow(
            run {
                val launch = settingsStore.launchPlaybackPreference()
                SettingsUiState(
                    currentVersion = currentVersion,
                    warnOnMeteredConnection = settingsStore.warnOnMeteredConnection,
                    animateStationLayout = settingsStore.animateStationLayout,
                    showMiniPlayer = settingsStore.showMiniPlayer,
                    launchPlaybackMode = launch.mode,
                    launchStationId = launch.stationId,
                    timeshiftBufferSizeMb = settingsStore.timeshiftBufferSizeMb,
                    themePalette = ThemePaletteId.fromStorage(settingsStore.themePaletteKey),
                )
            },
        )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val backupIO = StationBackupIO(repository)

    fun setAnimateStationLayout(value: Boolean) {
        settingsStore.animateStationLayout = value
        _uiState.value = _uiState.value.copy(animateStationLayout = value)
    }

    fun setShowMiniPlayer(value: Boolean) {
        settingsStore.showMiniPlayer = value
        _uiState.value = _uiState.value.copy(showMiniPlayer = value)
    }

    fun setLaunchPlaybackOff() = publishLaunch(LaunchPlaybackMode.OFF, stationId = null, stationName = null)

    fun setLaunchPlaybackLast() = publishLaunch(LaunchPlaybackMode.LAST, stationId = null, stationName = null)

    fun setLaunchPlaybackStation(station: RadioStation) =
        publishLaunch(LaunchPlaybackMode.STATION, station.id, station.name)

    /** Reloads the picker after import or restoring curated stations. */
    fun refreshLaunchStations() {
        viewModelScope.launch { publishStations(repository.getAllStations()) }
    }

    private fun publishLaunch(
        mode: LaunchPlaybackMode,
        stationId: Long?,
        stationName: String?,
    ) {
        settingsStore.setLaunchPlayback(mode, stationId)
        _uiState.value =
            _uiState.value.copy(
                launchPlaybackMode = mode,
                launchStationId = stationId,
                launchStationName = stationName,
            )
    }

    private fun publishStations(stations: List<RadioStation>) {
        val id = _uiState.value.launchStationId
        _uiState.value =
            _uiState.value.copy(
                launchStations = stations,
                launchStationsLoaded = true,
                launchStationName = stations.find { it.id == id }?.name,
            )
    }

    fun setWarnOnMeteredConnection(value: Boolean) {
        settingsStore.warnOnMeteredConnection = value
        _uiState.value = _uiState.value.copy(warnOnMeteredConnection = value)
    }

    fun setTimeshiftBufferSizeMb(value: Int) {
        settingsStore.timeshiftBufferSizeMb = value
        _uiState.value = _uiState.value.copy(timeshiftBufferSizeMb = value)
    }

    fun setThemePalette(value: ThemePaletteId) {
        settingsStore.themePaletteKey = value.storageKey
        ThemePreferences.publish(
            ThemePreference(
                mode = ThemeMode.fromStorage(settingsStore.themeModeKey),
                palette = value,
            ),
        )
        _uiState.value = _uiState.value.copy(themePalette = value)
    }

    init {
        // Skipped when an app store (F-Droid) installed us — it handles updates itself, and the
        // GitHub request would be a needless network call from a store-managed install.
        viewModelScope.launch { publishStations(repository.getAllStations()) }
        if (checkForUpdates) {
            viewModelScope.launch {
                // Silent on failure (updateChecker returns null) — leaves updateStatus at UNKNOWN,
                // so the footer just shows the version with no claim about being up to date or not.
                val latest = updateChecker.latestRelease() ?: return@launch
                val isNewer = isNewerVersion(currentVersion, latest.version)
                val status = if (isNewer) UpdateStatus.AVAILABLE else UpdateStatus.UP_TO_DATE
                _uiState.value =
                    _uiState.value.copy(
                        updateStatus = status,
                        updateUrl = latest.url.takeIf { status == UpdateStatus.AVAILABLE },
                    )
            }
        }
    }

    /**
     * Plain suspend function (not launched internally) so callers get the JSON back to write to a
     * file. Returns `null` if there are no saved stations to export.
     */
    suspend fun exportStationsJson(): String? = backupIO.export()

    /**
     * Plain suspend function so callers get the [ImportResult] back to show to the user. Accepts a
     * JSON stations backup or an OPML/M3U/PLS playlist — see [StationBackupIO.import].
     */
    suspend fun importStations(
        context: Context,
        content: String,
    ): ImportResult = backupIO.import(context, content)

    /**
     * Re-inserts any [CuratedStations.pack] entry the user deleted, via
     * [RadioStationRepository.insertStationIfAbsent] (default [NameCollisionPolicy.SKIP]) so a
     * still-present curated station is never duplicated. [context] resolves each entry's bundled
     * icon, same as `MainViewModel.seedCuratedStationsIfNeeded`. Returns how many were restored.
     */
    suspend fun restoreCuratedStations(context: Context): Int =
        CuratedStations.pack.count { station ->
            repository.insertStationIfAbsent(CuratedStations.withResolvedIcon(context, station)) != null
        }

    companion object {
        fun provideFactory(
            repository: RadioStationRepository,
            settingsStore: SettingsStore,
            currentVersion: String,
            checkForUpdates: Boolean = true,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                SettingsViewModel(repository, settingsStore, currentVersion, checkForUpdates = checkForUpdates)
            }
    }
}
