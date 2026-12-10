package com.freqcast.ui.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.FileInputStream

class RollingBufferTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `capacity must be positive`() {
        assertThrows(IllegalArgumentException::class.java) {
            RollingBuffer(tempFolder.newFile("buffer.tmp"), capacityBytes = 0)
        }
    }

    @Test
    fun `append rejects overflowing source ranges`() {
        val buffer = RollingBuffer(tempFolder.newFile("buffer.tmp"), capacityBytes = 4)
        try {
            assertThrows(IllegalArgumentException::class.java) {
                buffer.append(byteArrayOf(1), offset = Int.MAX_VALUE - 2, length = 8)
            }
        } finally {
            buffer.close()
        }
    }

    @Test
    fun `keeps only the newest bytes once capacity is exceeded`() {
        val file = tempFolder.newFile("buffer.tmp")
        val buffer = RollingBuffer(file, capacityBytes = 4)
        try {
            buffer.append(byteArrayOf(1, 2, 3, 4, 5, 6))
            val destination = ByteArray(4)

            val read = buffer.readAt(position = 0, destination, 0, destination.size)

            assertEquals(2L, buffer.oldestBytePosition())
            assertEquals(6L, buffer.totalBytesWritten())
            assertEquals(2L, read.position)
            assertEquals(4, read.bytesRead)
            assertArrayEquals(byteArrayOf(3, 4, 5, 6), destination)
        } finally {
            buffer.close()
        }
    }

    @Test
    fun `reads bytes across the physical wrap point in order`() {
        val file = tempFolder.newFile("buffer.tmp")
        val buffer = RollingBuffer(file, capacityBytes = 4)
        try {
            buffer.append(byteArrayOf(1, 2, 3))
            buffer.append(byteArrayOf(4, 5))
            val destination = ByteArray(4)

            val read = buffer.readAt(position = 1, destination, 0, destination.size)

            assertEquals(1L, read.position)
            assertEquals(4, read.bytesRead)
            assertArrayEquals(byteArrayOf(2, 3, 4, 5), destination)
        } finally {
            buffer.close()
        }
    }

    @Test
    fun `copies a byte range across the physical wrap point`() {
        val file = tempFolder.newFile("buffer.tmp")
        val buffer = RollingBuffer(file, capacityBytes = 4)
        try {
            buffer.append(byteArrayOf(1, 2, 3, 4, 5))
            val output = ByteArrayOutputStream()

            FileInputStream(file).use { input ->
                assertEquals(4L, buffer.copyRangeTo(input, output, startPosition = 0, endPosition = 5))
            }

            assertArrayEquals(byteArrayOf(2, 3, 4, 5), output.toByteArray())
        } finally {
            buffer.close()
        }
    }

    @Test
    fun `copying a fully evicted range reports no bytes copied`() {
        val file = tempFolder.newFile("buffer.tmp")
        val buffer = RollingBuffer(file, capacityBytes = 4)
        try {
            buffer.append(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            val output = ByteArrayOutputStream()

            val copied =
                FileInputStream(file).use { input ->
                    buffer.copyRangeTo(input, output, startPosition = 0, endPosition = 4)
                }

            assertEquals(0L, copied)
            assertArrayEquals(byteArrayOf(), output.toByteArray())
        } finally {
            buffer.close()
        }
    }
}
