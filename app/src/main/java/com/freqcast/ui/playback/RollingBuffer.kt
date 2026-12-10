package com.freqcast.ui.playback

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

internal class RollingBuffer(
    val file: File,
    private val capacityBytes: Long,
) : AutoCloseable {
    private val randomAccessFile: RandomAccessFile
    private var totalBytes = 0L

    init {
        require(capacityBytes > 0) { "capacityBytes must be positive" }
        randomAccessFile = RandomAccessFile(file, "rw").apply { setLength(0L) }
    }

    @Synchronized
    fun append(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        require(offset >= 0 && length >= 0 && offset <= bytes.size && length <= bytes.size - offset)
        if (length == 0) return

        val skippedBytes = (length - capacityBytes).coerceAtLeast(0).toInt()
        val bytesToWrite = length - skippedBytes
        var sourceOffset = offset + skippedBytes
        var position = (totalBytes + skippedBytes) % capacityBytes
        var remaining = bytesToWrite
        while (remaining > 0) {
            val chunkSize = minOf(remaining.toLong(), capacityBytes - position).toInt()
            randomAccessFile.seek(position)
            randomAccessFile.write(bytes, sourceOffset, chunkSize)
            sourceOffset += chunkSize
            remaining -= chunkSize
            position = (position + chunkSize) % capacityBytes
        }
        totalBytes += length
    }

    fun append(bytes: ByteArray) = append(bytes, 0, bytes.size)

    @Synchronized
    fun totalBytesWritten(): Long = totalBytes

    @Synchronized
    fun oldestBytePosition(): Long = (totalBytes - capacityBytes).coerceAtLeast(0L)

    @Synchronized
    fun openReader(): RandomAccessFile {
        ensureOpen()
        return RandomAccessFile(file, "r")
    }

    @Synchronized
    fun readAt(
        position: Long,
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): ReadResult = readAt(randomAccessFile, position, destination, offset, length)

    @Synchronized
    fun readAt(
        reader: RandomAccessFile,
        position: Long,
        destination: ByteArray,
        offset: Int,
        length: Int,
    ): ReadResult {
        require(offset >= 0 && length >= 0 && offset <= destination.size && length <= destination.size - offset)
        if (length == 0) return ReadResult(position, 0)

        val actualPosition = maxOf(position, oldestBytePosition())
        val available = (totalBytes - actualPosition).coerceAtLeast(0L)
        if (available == 0L) return ReadResult(actualPosition, 0)

        val bytesToRead = minOf(length.toLong(), available).toInt()
        val physicalPosition = actualPosition % capacityBytes
        val firstChunkSize = minOf(bytesToRead.toLong(), capacityBytes - physicalPosition).toInt()
        reader.seek(physicalPosition)
        reader.readFully(destination, offset, firstChunkSize)

        val secondChunkSize = bytesToRead - firstChunkSize
        if (secondChunkSize > 0) {
            reader.seek(0L)
            reader.readFully(destination, offset + firstChunkSize, secondChunkSize)
        }
        return ReadResult(actualPosition, bytesToRead)
    }

    @Synchronized
    @Throws(IOException::class)
    fun copyRangeTo(
        input: FileInputStream,
        output: OutputStream,
        startPosition: Long,
        endPosition: Long,
    ): Long {
        var position = maxOf(startPosition, oldestBytePosition())
        val end = minOf(endPosition, totalBytes)
        val buffer = ByteArray(COPY_CHUNK_BYTES)
        var bytesCopied = 0L
        while (position < end) {
            val physicalPosition = position % capacityBytes
            val chunkSize =
                minOf(
                    (end - position).toInt(),
                    (capacityBytes - physicalPosition).toInt(),
                    buffer.size,
                )
            val byteBuffer = ByteBuffer.wrap(buffer, 0, chunkSize)
            input.channel.position(physicalPosition)
            while (byteBuffer.hasRemaining()) {
                if (input.channel.read(byteBuffer) <= 0) throw IOException("Unexpected end of timeshift buffer")
            }
            output.write(buffer, 0, chunkSize)
            position += chunkSize
            bytesCopied += chunkSize
        }
        return bytesCopied
    }

    @Synchronized
    fun ensureOpen() {
        check(randomAccessFile.channel.isOpen) { "Rolling buffer is closed" }
    }

    @Synchronized
    override fun close() {
        if (randomAccessFile.channel.isOpen) randomAccessFile.close()
    }

    data class ReadResult(
        val position: Long,
        val bytesRead: Int,
    )

    companion object {
        private const val COPY_CHUNK_BYTES = 8 * 1024
    }
}
