package com.freqcast.ui.playback

import android.content.Context

/**
 * Persists app-wide user preferences, mirroring [PlaybackStateStore]'s SharedPreferences-backed shape.
 */
class SettingsStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var warnOnMeteredConnection: Boolean
        get() = prefs.getBoolean(KEY_WARN_ON_METERED, false)
        set(value) = prefs.edit().putBoolean(KEY_WARN_ON_METERED, value).apply()

    /** Timeshift (rewind) buffer size in MB. See [TimeshiftBufferSize] for the selectable presets. */
    var timeshiftBufferSizeMb: Int
        get() = prefs.getInt(KEY_TIMESHIFT_BUFFER_SIZE_MB, TimeshiftBufferSize.DEFAULT_MB)
        set(value) = prefs.edit().putInt(KEY_TIMESHIFT_BUFFER_SIZE_MB, value).apply()

    /**
     * Whether [com.freqcast.data.CuratedStations.pack] has already been inserted into a fresh
     * install's station list. Guards `MainViewModel.seedCuratedStationsIfNeeded` so it only ever
     * runs once per install - without this, a user who later deletes some or all of the pack
     * would see it silently reappear on a later launch.
     */
    var hasSeededCuratedPack: Boolean
        get() = prefs.getBoolean(KEY_SEEDED_CURATED_PACK, false)
        set(value) = prefs.edit().putBoolean(KEY_SEEDED_CURATED_PACK, value).apply()

    /**
     * Whether the one-time swipe-to-reveal hint (peek animation on the first curated station,
     * see `StationItem`'s `playSwipeHint`) has already been shown.
     */
    var hasShownSwipeHint: Boolean
        get() = prefs.getBoolean(KEY_SHOWN_SWIPE_HINT, false)
        set(value) = prefs.edit().putBoolean(KEY_SHOWN_SWIPE_HINT, value).apply()

    /**
     * Whether the main screen shows stations as a grid of icons instead of the list.
     * Default is the list (ADR-0065).
     */
    var stationListIsGrid: Boolean
        get() = prefs.getBoolean(KEY_STATION_LIST_IS_GRID, false)
        set(value) = prefs.edit().putBoolean(KEY_STATION_LIST_IS_GRID, value).apply()

    /**
     * Whether switching the station list and grid plays the shared-bounds morph.
     * Off skips [androidx.compose.animation.SharedTransitionLayout] entirely (ADR-0067).
     */
    var animateStationLayout: Boolean
        get() = prefs.getBoolean(KEY_ANIMATE_STATION_LAYOUT, true)
        set(value) = prefs.edit().putBoolean(KEY_ANIMATE_STATION_LAYOUT, value).apply()

    /** Whether the main screen keeps its bottom mini-player. */
    var showMiniPlayer: Boolean
        get() = prefs.getBoolean(KEY_SHOW_MINI_PLAYER, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_MINI_PLAYER, value).apply()

    fun launchPlaybackPreference(): LaunchPlaybackPreference {
        val mode = LaunchPlaybackMode.fromStorage(prefs.getString(KEY_LAUNCH_PLAYBACK, null))
        val stationId = prefs.getLong(KEY_LAUNCH_STATION_ID, NO_STATION_ID).takeIf { it != NO_STATION_ID }
        return LaunchPlaybackPreference(mode, stationId)
    }

    /** [stationId] is kept only for [LaunchPlaybackMode.STATION]. Other modes drop a previous pin. */
    fun setLaunchPlayback(
        mode: LaunchPlaybackMode,
        stationId: Long? = null,
    ) {
        val editor = prefs.edit().putString(KEY_LAUNCH_PLAYBACK, mode.storageKey)
        if (mode == LaunchPlaybackMode.STATION && stationId != null) {
            editor.putLong(KEY_LAUNCH_STATION_ID, stationId)
        } else {
            editor.remove(KEY_LAUNCH_STATION_ID)
        }
        editor.apply()
    }

    /**
     * [com.freqcast.ui.theme.ThemeMode.storageKey]. Unknown values are read back as `dark`
     * by [com.freqcast.ui.theme.ThemeMode.fromStorage]. The settings UI writes `dark` only.
     */
    var themeModeKey: String
        get() = prefs.getString(KEY_THEME_MODE, DEFAULT_THEME_MODE) ?: DEFAULT_THEME_MODE
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value).apply()

    /**
     * [com.freqcast.ui.theme.ThemePaletteId.storageKey]. Unknown values are read back as `amber`.
     */
    var themePaletteKey: String
        get() = prefs.getString(KEY_THEME_PALETTE, DEFAULT_THEME_PALETTE) ?: DEFAULT_THEME_PALETTE
        set(value) = prefs.edit().putString(KEY_THEME_PALETTE, value).apply()

    companion object {
        private const val PREFS_NAME = "settings"
        private const val KEY_WARN_ON_METERED = "warn_on_metered_connection"
        private const val KEY_TIMESHIFT_BUFFER_SIZE_MB = "timeshift_buffer_size_mb"
        private const val KEY_SEEDED_CURATED_PACK = "seeded_curated_pack"
        private const val KEY_SHOWN_SWIPE_HINT = "shown_swipe_hint"
        private const val KEY_STATION_LIST_IS_GRID = "station_list_is_grid"
        private const val KEY_ANIMATE_STATION_LAYOUT = "animate_station_layout"
        private const val KEY_SHOW_MINI_PLAYER = "show_mini_player"
        private const val KEY_LAUNCH_PLAYBACK = "launch_playback"
        private const val KEY_LAUNCH_STATION_ID = "launch_station_id"
        private const val NO_STATION_ID = Long.MIN_VALUE
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_THEME_PALETTE = "theme_palette"
        private const val DEFAULT_THEME_MODE = "dark"
        private const val DEFAULT_THEME_PALETTE = "amber"
    }
}

/** Selectable presets for [SettingsStore.timeshiftBufferSizeMb], with their approximate rewind window at 128 kbps. */
enum class TimeshiftBufferSize(
    val mb: Int,
    val approxMinutes: Int,
) {
    SMALL(15, 12),
    DEFAULT(30, 25),
    LARGE(60, 50),
    EXTRA_LARGE(120, 100),
    ;

    companion object {
        const val DEFAULT_MB = 30
    }
}
