package com.freqcast.ui.playback

import android.content.Context
import com.freqcast.data.AlarmRepository
import com.freqcast.data.RadioStationRepository

/**
 * A start command may play a URL the user already saved: a library station, a wake-up alarm
 * (the alarm keeps its own copy of the URL), or the station the player and the widget already
 * remember. Anything else is refused (ADR-0075).
 */
internal fun allowsPlaybackUrl(
    url: String,
    libraryUrls: Iterable<String>,
    alarmUrls: Iterable<String?>,
    rememberedUrls: Iterable<String?>,
): Boolean =
    libraryUrls.any { it == url } ||
        alarmUrls.any { it == url } ||
        rememberedUrls.any { it == url }

internal suspend fun allowsPlaybackUrl(
    context: Context,
    url: String,
): Boolean {
    val playback = PlaybackStateStore(context)
    return allowsPlaybackUrl(
        url = url,
        libraryUrls = RadioStationRepository.create(context).getAllStations().map { it.streamUrl },
        alarmUrls = AlarmRepository.create(context).getAllAlarms().map { it.streamUrl },
        rememberedUrls =
            listOf(
                playback.restore()?.streamUrl,
                playback.lastPlayed()?.streamUrl,
                WidgetStateStore(context).restore()?.streamUrl,
            ),
    )
}
