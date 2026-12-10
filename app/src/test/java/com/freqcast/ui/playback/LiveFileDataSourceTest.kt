package com.freqcast.ui.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class LiveFileDataSourceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `open throws when the buffer file does not exist`() {
        val file = tempFolder.newFile("buffer.tmp")
        val buffer = RollingBuffer(file, 16)
        val dataSource = LiveFileDataSource(buffer)
        file.delete()

        val thrown =
            assertThrows(DataSourceException::class.java) {
                dataSource.open(DataSpec(Uri.fromFile(file)))
            }

        assertEquals(androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, thrown.reason)
        buffer.close()
    }

    @Test
    fun `open wraps an unexpected failure opening the buffer`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        val dataSource = LiveFileDataSource(buffer)
        buffer.close()

        assertThrows(DataSourceException::class.java) {
            dataSource.open(DataSpec(Uri.fromFile(buffer.file)))
        }
    }

    @Test
    fun `read returns end of input once the recorder has stopped and no more data arrives`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        buffer.append(ByteArray(10))
        val dataSource = LiveFileDataSource(buffer, blockTimeoutMs = 50L, isRecordingSupplier = { false })
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)).buildUpon().setPosition(10L).build())

        assertEquals(C.RESULT_END_OF_INPUT, dataSource.read(ByteArray(8), 0, 8))
        buffer.close()
    }

    @Test
    fun `read returns zero when still recording but no new data has arrived yet`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        buffer.append(ByteArray(10))
        val dataSource = LiveFileDataSource(buffer, blockTimeoutMs = 50L, isRecordingSupplier = { true })
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)).buildUpon().setPosition(10L).build())

        assertEquals(0, dataSource.read(ByteArray(8), 0, 8))
        buffer.close()
    }

    @Test
    fun `interrupted wait preserves the thread interrupt flag`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        val dataSource = LiveFileDataSource(buffer, isRecordingSupplier = { true })
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)))

        try {
            Thread.currentThread().interrupt()

            assertEquals(0, dataSource.read(ByteArray(1), 0, 1))
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
            dataSource.close()
            buffer.close()
        }
    }

    @Test
    fun `read returns available bytes in logical order across the ring wrap`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 4)
        buffer.append(byteArrayOf(1, 2, 3, 4, 5, 6))
        val dataSource =
            LiveFileDataSource(
                buffer = buffer,
                startPositionOverride = { 2L },
            )
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)))
        val bytes = ByteArray(4)

        assertEquals(4, dataSource.read(bytes, 0, bytes.size))
        assertArrayEquals(byteArrayOf(3, 4, 5, 6), bytes)
        buffer.close()
    }

    @Test
    fun `start position override opens at the live edge instead of the beginning`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        buffer.append(byteArrayOf(1, 2, 3, 4))
        val dataSource = LiveFileDataSource(buffer, startPositionOverride = { buffer.totalBytesWritten() })
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)))

        buffer.append(byteArrayOf(5, 6))
        val bytes = ByteArray(2)

        assertEquals(2, dataSource.read(bytes, 0, bytes.size))
        assertArrayEquals(byteArrayOf(5, 6), bytes)
        buffer.close()
    }

    @Test
    fun `getUri is null before open and set after`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        val dataSource = LiveFileDataSource(buffer)

        assertNull(dataSource.getUri())
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)))
        assertTrue(dataSource.getUri().toString().endsWith("buffer.tmp"))
        buffer.close()
    }

    @Test
    fun `close ends reads without closing the shared rolling buffer`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), 16)
        buffer.append(byteArrayOf(1, 2))
        val dataSource = LiveFileDataSource(buffer)
        dataSource.open(DataSpec(Uri.fromFile(buffer.file)))

        dataSource.close()

        assertEquals(C.RESULT_END_OF_INPUT, dataSource.read(ByteArray(4), 0, 4))
        assertEquals(2L, buffer.totalBytesWritten())
        buffer.close()
    }

    @Test
    fun `open reader remains readable after the buffer is closed and unlinked`() {
        val bufferFile = tempFolder.newFile("buffer.tmp")
        val buffer = RollingBuffer(bufferFile, 16)
        buffer.append(byteArrayOf(1, 2, 3))
        val dataSource = LiveFileDataSource(buffer, isRecordingSupplier = { false })
        dataSource.open(DataSpec(Uri.fromFile(bufferFile)))

        try {
            buffer.close()
            assertTrue(bufferFile.delete())
            val bytes = ByteArray(3)

            assertEquals(3, dataSource.read(bytes, 0, bytes.size))
            assertArrayEquals(byteArrayOf(1, 2, 3), bytes)
        } finally {
            dataSource.close()
            buffer.close()
        }
    }

    @Test
    fun `new timeshift playback source opens at the live edge`() {
        val server = MockWebServer()
        server.start()
        val controller = TimeshiftController(tempFolder.root)
        try {
            val body = ByteArray(100_000) { if (it == 0) 0 else 1 }
            server.enqueue(
                MockResponse()
                    .setBody(Buffer().write(body))
                    .throttleBody(1024, 100, TimeUnit.MILLISECONDS),
            )
            val factory = controller.start(server.url("/stream").toString(), onError = {}, maxBufferBytes = 4_096L)
            awaitTrue { controller.bufferedDurationMs() > 0 }

            val dataSource = factory.createDataSource()
            val bufferFile = controller.currentBufferFile()!!
            dataSource.open(DataSpec(Uri.fromFile(bufferFile)))
            val firstByte = ByteArray(1)

            assertEquals(1, dataSource.read(firstByte, 0, firstByte.size))
            assertEquals(1.toByte(), firstByte[0])

            dataSource.close()
        } finally {
            controller.stop()
            server.shutdown()
        }
    }

    private fun awaitTrue(
        timeoutMs: Long = 5000L,
        poll: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (poll()) return
            Thread.sleep(20)
        }
        assertTrue("condition not met within ${timeoutMs}ms", poll())
    }
}
