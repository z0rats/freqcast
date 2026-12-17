package com.freqcast.ui.playback

import android.content.Context

/**
 * Two records of the station that was started:
 *
 * - [restore] is the station to bring back if the system kills the service mid-playback
 *   (a null [android.app.Service.onStartCommand] intent). [clear] drops it on an explicit stop,
 *   so a station the user turned off is not resurrected by a process restart (ADR-0021).
 * - [lastPlayed] is the station Android Auto / a headset play button should start when the player
 *   is empty (ADR-0072). It survives [clear].
 */
class PlaybackStateStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(
        stationName: String?,
        streamUrl: String,
    ) {
        prefs
            .edit()
            .putString(KEY_STATION_NAME, stationName)
            .putString(KEY_STREAM_URL, streamUrl)
            .putString(KEY_LAST_STATION_NAME, stationName)
            .putString(KEY_LAST_STREAM_URL, streamUrl)
            .apply()
    }

    /** Drops the in-progress record. [lastPlayed] stays, and is filled from that record if it was never stored. */
    fun clear() {
        val editor = prefs.edit()
        if (prefs.getString(KEY_LAST_STREAM_URL, null) == null) {
            val activeUrl = prefs.getString(KEY_STREAM_URL, null)
            if (activeUrl != null) {
                editor
                    .putString(KEY_LAST_STATION_NAME, prefs.getString(KEY_STATION_NAME, null))
                    .putString(KEY_LAST_STREAM_URL, activeUrl)
            }
        }
        editor.remove(KEY_STATION_NAME).remove(KEY_STREAM_URL).apply()
    }

    fun restore(): Saved? = read(KEY_STATION_NAME, KEY_STREAM_URL)

    /** Last station started, including after [clear]. Falls back to [restore] for installs that predate the split. */
    fun lastPlayed(): Saved? = read(KEY_LAST_STATION_NAME, KEY_LAST_STREAM_URL) ?: restore()

    private fun read(
        nameKey: String,
        urlKey: String,
    ): Saved? {
        val url = prefs.getString(urlKey, null) ?: return null
        return Saved(stationName = prefs.getString(nameKey, null), streamUrl = url)
    }

    data class Saved(
        val stationName: String?,
        val streamUrl: String,
    )

    companion object {
        private const val PREFS_NAME = "playback_state"
        private const val KEY_STATION_NAME = "station_name"
        private const val KEY_STREAM_URL = "stream_url"
        private const val KEY_LAST_STATION_NAME = "last_station_name"
        private const val KEY_LAST_STREAM_URL = "last_stream_url"
    }
}
