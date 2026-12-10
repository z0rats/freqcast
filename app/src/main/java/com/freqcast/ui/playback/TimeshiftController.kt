package com.freqcast.ui.playback

import androidx.media3.datasource.DataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Owns the recording buffer and seek math for timeshift (rewind) playback of single-URL streams.
 * [RadioPlaybackService] delegates all buffer-file/recorder bookkeeping here so it only has to
 * deal with [DataSource.Factory] instances when wiring up ExoPlayer media sources.
 */
class TimeshiftController(
    private val cacheDir: File,
) {
    private var bufferFile: File? = null
    private var recorder: StreamRecorder? = null
    private var atLiveEdge: Boolean = true

    // Deliberately not the caller's scope: exportClip() must survive a service teardown
    // (RadioPlaybackService.onDestroy() cancels its own serviceScope) mid-copy.
    private val exportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Absolute position within the buffer timeline (ms since recording started), as of [lastPositionAnchorMs]. */
    private var lastPositionMs: Long = 0L
    private var lastPositionAnchorMs: Long = 0L

    /** Starts recording [streamUrl] to a fresh buffer file and returns a data source factory to play it back live. */
    fun start(
        streamUrl: String,
        onError: (Throwable) -> Unit,
        onMetadata: (String) -> Unit = {},
        maxBufferBytes: Long = TimeshiftBufferSize.DEFAULT_MB * 1024L * 1024L,
    ): DataSource.Factory {
        stop()
        val file = File(cacheDir, "timeshift_${streamUrl.hashCode().toString(36)}.tmp")
        file.createNewFile()
        bufferFile = file
        val newRecorder = StreamRecorder(streamUrl, file, maxBufferBytes)
        recorder = newRecorder
        atLiveEdge = true
        lastPositionMs = 0L
        lastPositionAnchorMs = System.currentTimeMillis()
        newRecorder.start(onError, onMetadata)
        return dataSourceFactory(newRecorder)
    }

    fun stop() {
        recorder?.stop()
        recorder = null
        bufferFile?.takeIf { it.exists() }?.delete()
        bufferFile = null
    }

    fun currentBufferFile(): File? = bufferFile

    private fun currentAbsolutePositionMs(): Long = lastPositionMs + (System.currentTimeMillis() - lastPositionAnchorMs)

    /** Duration of audio currently retained in the rolling buffer, or 0 if not recording. */
    fun bufferedDurationMs(): Long {
        val rec = recorder ?: return 0L
        val now = System.currentTimeMillis()
        return (
            elapsedAtBytePosition(rec.getCurrentLength(), rec, now) -
                elapsedAtBytePosition(rec.getOldestBytePosition(), rec, now)
        ).coerceAtLeast(0L)
    }

    /** How far behind the live edge playback currently sits, in ms. 0 when at live. */
    fun offsetFromLiveMs(): Long {
        val rec = recorder ?: return 0L
        if (atLiveEdge) return 0L
        val now = System.currentTimeMillis()
        val livePositionMs = elapsedAtBytePosition(rec.getCurrentLength(), rec, now)
        val oldestPositionMs = elapsedAtBytePosition(rec.getOldestBytePosition(), rec, now)
        val playbackPositionMs = maxOf(currentAbsolutePositionMs(), oldestPositionMs)
        return (livePositionMs - playbackPositionMs).coerceIn(0L, livePositionMs - oldestPositionMs)
    }

    /** Returns a data source factory positioned [ms] further behind live than the current position, or null if not recording. */
    fun seekBackward(ms: Long): DataSource.Factory? = seekToOffsetFromLive(offsetFromLiveMs() + ms)

    /** Returns a data source factory positioned at the live edge, or null if not recording. */
    fun seekToLive(): DataSource.Factory? = seekToOffsetFromLive(0L)

    /** Returns a data source factory positioned [offsetMs] behind the live edge, or null if not recording. */
    fun seekToOffsetFromLive(offsetMs: Long): DataSource.Factory? {
        val rec = recorder ?: return null
        if (bufferFile == null) return null
        val now = System.currentTimeMillis()
        val clampedOffsetMs = offsetMs.coerceAtLeast(0L)
        val livePositionMs = elapsedAtBytePosition(rec.getCurrentLength(), rec, now)
        val oldestPositionMs = elapsedAtBytePosition(rec.getOldestBytePosition(), rec, now)
        val targetMs = (livePositionMs - clampedOffsetMs).coerceAtLeast(oldestPositionMs)

        // ExoPlayer often ignores seekTo(ms) for live-style progressive source (C.LENGTH_UNSET).
        // Seek by reopening source at byte offset corresponding to targetMs.
        val targetBytes =
            bytesForDuration(
                targetMs,
                rec,
                now,
            ).coerceIn(rec.getOldestBytePosition(), rec.getCurrentLength())

        lastPositionMs = targetMs
        lastPositionAnchorMs = now
        atLiveEdge = clampedOffsetMs == 0L

        val isLive = atLiveEdge
        return dataSourceFactory(
            rec,
            startPositionOverride = {
                if (isLive) rec.getCurrentLength() else targetBytes
            },
        )
    }

    fun isAtLive(): Boolean = atLiveEdge

    fun hasTimeshift(): Boolean = recorder?.isRecording() == true

    /**
     * At the live edge this is just the recorder's latest-seen title. Off the live edge (after a
     * timeshift seek), the latest title would be wrong - it's whatever's airing *now*, not what was
     * playing at the buffer position actually being listened to - so it's looked up by position
     * instead via [StreamRecorder.getTrackTitleAt].
     */
    fun currentTrackTitle(): String? {
        val rec = recorder ?: return null
        if (atLiveEdge) return rec.getCurrentTrackTitle()
        val now = System.currentTimeMillis()
        val oldestPositionMs = elapsedAtBytePosition(rec.getOldestBytePosition(), rec, now)
        return rec.getTrackTitleAt(maxOf(currentAbsolutePositionMs(), oldestPositionMs))
    }

    /** MP3/AAC or null (unknown, or a container out of clip-export's scope) - see [StreamRecorder.getClipFormat]. */
    fun currentClipFormat(): ClipFormat? = recorder?.getClipFormat()

    /**
     * Copies the last [durationMs] of the buffer (clamped to what's actually buffered) to
     * [destination], then reports success on the main thread via [onResult].
     *
     * The buffer file's read handle is opened synchronously, before any suspension point, and only
     * *then* is the actual copy handed off to [exportScope]. That ordering matters: [stop] (e.g. on
     * station switch) unlinks [bufferFile] but Android/Linux keep an already-open fd's inode
     * readable after unlink - so as long as the open happens before this function could possibly be
     * suspended and a concurrent [stop] gets to run first, the read stays valid even if the file
     * disappears from the directory mid-copy.
     */
    fun exportClip(
        durationMs: Long,
        destination: File,
        onResult: (Boolean) -> Unit,
    ) {
        val rec = recorder
        val file = bufferFile
        if (rec == null || file == null) {
            onResult(false)
            return
        }
        val input =
            try {
                FileInputStream(file)
            } catch (e: IOException) {
                onResult(false)
                return
            }

        val now = System.currentTimeMillis()
        val endByte = rec.getCurrentLength()
        val clipBytes = bytesForDuration(durationMs, rec, now)
        val startByte = (endByte - clipBytes).coerceAtLeast(rec.getOldestBytePosition())

        exportScope.launch {
            val success =
                try {
                    val bytesCopied =
                        input.use { inStream ->
                            FileOutputStream(destination).use { out ->
                                rec.rollingBuffer.copyRangeTo(inStream, out, startByte, endByte)
                            }
                        }
                    bytesCopied > 0L
                } catch (e: IOException) {
                    false
                }
            withContext(Dispatchers.Main) { onResult(success) }
        }
    }

    /** Byte offset [ms] into the buffer, extrapolated from the average bytes-per-ms recorded so far. */
    private fun bytesForDuration(
        ms: Long,
        rec: StreamRecorder,
        now: Long,
    ): Long {
        val bytesTotal = rec.getCurrentLength()
        val elapsedMs = (now - rec.getStartTimeMs()).coerceAtLeast(1L)
        return if (bytesTotal > 0) {
            ((ms.toDouble() * bytesTotal) / elapsedMs).toLong().coerceIn(0L, bytesTotal)
        } else {
            0L
        }
    }

    private fun elapsedAtBytePosition(
        bytePosition: Long,
        rec: StreamRecorder,
        now: Long,
    ): Long {
        val totalBytes = rec.getCurrentLength()
        if (totalBytes <= 0) return 0L
        val elapsedMs = (now - rec.getStartTimeMs()).coerceAtLeast(0L)
        return (bytePosition.toDouble() / totalBytes * elapsedMs).toLong()
    }

    private fun dataSourceFactory(
        rec: StreamRecorder,
        startPositionOverride: (() -> Long)? = { rec.getCurrentLength() },
    ): DataSource.Factory =
        LiveFileDataSource.Factory(
            buffer = rec.rollingBuffer,
            startPositionOverride = startPositionOverride,
            isRecordingSupplier = { rec.isRecording() },
        )
}
