package com.freqcast.ui.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.RandomAccessFile

/**
 * DataSource that reads a live logical byte stream from [RollingBuffer].
 * When read position reaches the current write position, it waits for more data.
 */
@UnstableApi
internal class LiveFileDataSource(
    private val buffer: RollingBuffer,
    private val blockTimeoutMs: Long = 5000L,
    private val startPositionOverride: (() -> Long)? = null,
    private val isRecordingSupplier: () -> Boolean = { true },
) : BaseDataSource(false) {
    private var uri: Uri? = null
    private var opened = false
    private var readPosition = 0L
    private var reader: RandomAccessFile? = null

    @Throws(DataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = Uri.fromFile(buffer.file)
        try {
            if (!buffer.file.exists()) {
                throw DataSourceException(
                    "Buffer file does not exist",
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                )
            }
            buffer.ensureOpen()
            reader = buffer.openReader()
            readPosition = maxOf(startPositionOverride?.invoke() ?: dataSpec.position, buffer.oldestBytePosition())
        } catch (e: DataSourceException) {
            reader?.close()
            reader = null
            throw e
        } catch (e: Exception) {
            reader?.close()
            reader = null
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        opened = true
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    @Throws(DataSourceException::class)
    override fun read(
        target: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (!opened) return C.RESULT_END_OF_INPUT
        if (length == 0) return 0
        val activeReader = reader ?: return C.RESULT_END_OF_INPUT
        val deadline = System.currentTimeMillis() + blockTimeoutMs
        while (true) {
            try {
                val read = buffer.readAt(activeReader, readPosition, target, offset, length)
                if (read.bytesRead > 0) {
                    readPosition = read.position + read.bytesRead
                    bytesTransferred(read.bytesRead)
                    return read.bytesRead
                }
            } catch (e: Exception) {
                throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }

            if (!isRecordingSupplier()) return C.RESULT_END_OF_INPUT
            if (System.currentTimeMillis() >= deadline) return 0
            try {
                Thread.sleep(BLOCK_POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return 0
            }
        }
    }

    override fun getUri(): Uri? = uri

    @Throws(DataSourceException::class)
    override fun close() {
        uri = null
        try {
            reader?.close()
        } catch (e: Exception) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        } finally {
            reader = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    class Factory(
        private val buffer: RollingBuffer,
        private val blockTimeoutMs: Long = 5000L,
        private val startPositionOverride: (() -> Long)? = null,
        private val isRecordingSupplier: () -> Boolean = { true },
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            LiveFileDataSource(
                buffer = buffer,
                blockTimeoutMs = blockTimeoutMs,
                startPositionOverride = startPositionOverride,
                isRecordingSupplier = isRecordingSupplier,
            )
    }

    companion object {
        private const val BLOCK_POLL_MS = 100L
    }
}
