package com.freqcast.ui.playback

import android.content.Context
import android.content.Intent
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver

/**
 * Manifest receiver Media3 requires before the system will ask a dead session to resume
 * (Android Auto's automatic playback, a headset play key, the resumption card after reboot).
 * Starts the service only when there is a station to resume, so a play key with an empty
 * history does not promote a foreground service that never plays (ADR-0072).
 */
@UnstableApi
class PlaybackResumptionReceiver : MediaButtonReceiver() {
    override fun shouldStartForegroundService(
        context: Context,
        intent: Intent,
    ): Boolean = PlaybackStateStore(context).lastPlayed() != null
}
