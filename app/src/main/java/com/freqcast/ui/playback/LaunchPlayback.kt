package com.freqcast.ui.playback

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import com.freqcast.data.RadioStation
import java.util.concurrent.atomic.AtomicBoolean

/** What opening Freqcast should start, if anything. Default is [OFF] (ADR-0073). */
enum class LaunchPlaybackMode(
    val storageKey: String,
) {
    OFF("off"),
    LAST("last"),
    STATION("station"),
    ;

    companion object {
        fun fromStorage(value: String?): LaunchPlaybackMode = entries.find { it.storageKey == value } ?: OFF
    }
}

data class LaunchPlaybackPreference(
    val mode: LaunchPlaybackMode = LaunchPlaybackMode.OFF,
    val stationId: Long? = null,
)

/**
 * The station to start for [preference], or null when the choice is off, nothing has been played
 * yet, or the chosen station is no longer in [stations]. Never substitutes a different station.
 */
fun resolveLaunchStation(
    preference: LaunchPlaybackPreference,
    stations: List<RadioStation>,
    lastStreamUrl: String?,
): RadioStation? =
    when (preference.mode) {
        LaunchPlaybackMode.OFF -> null
        LaunchPlaybackMode.LAST -> lastStreamUrl?.let { url -> stations.find { it.streamUrl == url } }
        LaunchPlaybackMode.STATION -> preference.stationId?.let { id -> stations.find { it.id == id } }
    }

/**
 * True when nothing is actually in flight. A stopped player can still hold the previous media
 * item until the service dies; that leftover must not swallow the launch (ADR-0073).
 */
fun shouldStartLaunchPlayback(
    isPlaying: Boolean,
    isBuffering: Boolean,
    isRetryPending: Boolean,
): Boolean = !isPlaying && !isBuffering && !isRetryPending

/**
 * Silent ringer and a Do Not Disturb mode that does not allow media. Vibrate does not count:
 * it leaves media audible. Airplane mode is not a separate case — no validated network already
 * skips the launch, and Wi‑Fi in airplane mode is a normal connection.
 */
fun suppressesLaunchPlayback(
    ringerSilent: Boolean,
    interruptionFilter: Int,
    priorityAllowsMedia: Boolean,
): Boolean {
    if (ringerSilent) return true
    return when (interruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_NONE,
        NotificationManager.INTERRUPTION_FILTER_ALARMS,
        -> true

        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> !priorityAllowsMedia

        else -> false
    }
}

/**
 * This process already finished one launch attempt. A configuration change reads that and stays
 * quiet. A new [com.freqcast.ui.MainActivity] with no saved state tries again anyway: leaving the
 * app often keeps the process alive (ADR-0073).
 */
internal object LaunchPlaybackGate {
    private val attempted = AtomicBoolean(false)

    fun hasAttempted(): Boolean = attempted.get()

    fun markAttempted() {
        attempted.set(true)
    }

    fun resetForTests() {
        attempted.set(false)
    }
}

fun Context.suppressesLaunchPlayback(): Boolean {
    val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val notifications = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val priorityAllowsMedia =
        runCatching {
            val categories = notifications.notificationPolicy?.priorityCategories ?: return@runCatching true
            (categories and NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA) != 0
        }.getOrDefault(true)
    return suppressesLaunchPlayback(
        ringerSilent = audio.ringerMode == AudioManager.RINGER_MODE_SILENT,
        interruptionFilter = notifications.currentInterruptionFilter,
        priorityAllowsMedia = priorityAllowsMedia,
    )
}
