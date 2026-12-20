package com.freqcast.ui.playback.controller

import com.freqcast.data.RadioStation
import com.freqcast.util.StationNavigator

/**
 * Shared next/previous station action for the full player and the wide-screen detail pane.
 * A bound [controller] owns the library walk; without one the caller starts [onUnboundTarget].
 */
internal fun skipAdjacentStation(
    controller: PlaybackController?,
    fromStreamUrl: String?,
    forward: Boolean,
    networkAvailable: Boolean,
    stations: List<RadioStation> = emptyList(),
    onNetworkUnavailable: () -> Unit,
    onUnboundTarget: (RadioStation) -> Unit = {},
) {
    if (controller != null) {
        val result =
            if (forward) {
                controller.skipToNext(fromStreamUrl)
            } else {
                controller.skipToPrevious(fromStreamUrl)
            }
        if (result == ToggleResult.NETWORK_UNAVAILABLE) {
            onNetworkUnavailable()
        }
        return
    }
    if (!networkAvailable) {
        onNetworkUnavailable()
        return
    }
    val target =
        if (forward) {
            StationNavigator.next(stations, fromStreamUrl)
        } else {
            StationNavigator.previous(stations, fromStreamUrl)
        }
    if (target != null && target.streamUrl != fromStreamUrl) {
        onUnboundTarget(target)
    }
}
