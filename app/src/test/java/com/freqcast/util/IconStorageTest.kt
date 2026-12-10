package com.freqcast.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/** Uses native graphics (not the legacy Robolectric shadow) so BitmapFactory decodes real pixel data/dimensions. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class IconStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun sourceUriFor(
        width: Int,
        height: Int,
    ): Uri {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val file = File(context.cacheDir, "source_${width}x$height.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }

    private fun sourceBytesFor(
        width: Int,
        height: Int,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }

    @Test
    fun `contentUri is null for an emoji, a missing file, and a file outside station_icons`() {
        val outside = File(context.cacheDir, "not_an_icon.jpg").apply { writeText("x") }

        assertNull(IconStorage.contentUri(context, null))
        assertNull(IconStorage.contentUri(context, "📻"))
        assertNull(IconStorage.contentUri(context, "/no/such/station_icons/a.jpg"))
        assertNull(IconStorage.contentUri(context, outside.absolutePath))
    }

    @Test
    fun `isOwnContentUri matches only the station icon provider`() {
        assertTrue(
            IconStorage.isOwnContentUri(
                Uri.parse("content://com.freqcast.stationicons/icons/aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg"),
            ),
        )
        assertFalse(IconStorage.isOwnContentUri(Uri.parse("content://com.freqcast.fileprovider/station_icons/a.jpg")))
        assertFalse(IconStorage.isOwnContentUri(Uri.parse("content://other.authority/icons/a.jpg")))
        assertFalse(IconStorage.isOwnContentUri(Uri.parse("file:///data/station_icons/a.jpg")))
    }

    @Test
    fun `artworkJpeg is null for an emoji and returns the stored jpeg when it is already small`() {
        assertNull(IconStorage.artworkJpeg(context, null))
        assertNull(IconStorage.artworkJpeg(context, "📻"))

        val path = IconStorage.saveImage(context, sourceUriFor(64, 64))!!
        val bytes = IconStorage.artworkJpeg(context, path)
        assertNotNull(bytes)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size)
        assertNotNull(decoded)
        assertEquals(64, decoded!!.width)
        assertEquals(64, decoded.height)
    }

    @Test
    fun `artworkJpeg downscales an icon above the auto card limit`() {
        val path = IconStorage.saveImage(context, sourceUriFor(512, 512))!!

        val bytes = IconStorage.artworkJpeg(context, path)!!
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

        assertTrue(decoded.width <= IconStorage.AUTO_ARTWORK_MAX_PX)
        assertTrue(decoded.height <= IconStorage.AUTO_ARTWORK_MAX_PX)
        assertTrue(decoded.width > 0)
    }

    @Test
    fun `contentUri is null for a file in station_icons whose name is not a uuid jpg`() {
        val dir = File(context.filesDir, "station_icons").apply { mkdirs() }
        val file = File(dir, "logo.jpg").apply { writeBytes(byteArrayOf(1)) }

        assertNull(IconStorage.contentUri(context, file.absolutePath))
    }

    @Test
    fun `isImagePath is true only for absolute file paths, not emoji strings`() {
        assertTrue(IconStorage.isImagePath("/data/user/0/com.freqcast/files/station_icons/a.jpg"))
        assertFalse(IconStorage.isImagePath("📻"))
    }

    @Test
    fun `saveImage copies the picked image into app-private storage and it decodes back`() {
        val path = IconStorage.saveImage(context, sourceUriFor(64, 64))

        assertNotNull(path)
        assertTrue(IconStorage.isImagePath(path!!))
        assertTrue(File(path).exists())
        assertTrue(File(path).parentFile?.name == "station_icons")
        assertNotNull(IconStorage.decodeBitmap(path))
    }

    @Test
    fun `saveImage downscales an oversized image to the max dimension`() {
        val path = IconStorage.saveImage(context, sourceUriFor(2048, 1024))

        val decoded = IconStorage.decodeBitmap(path!!)
        assertNotNull(decoded)
        assertTrue(decoded!!.width <= 512)
        assertTrue(decoded.height <= 512)
    }

    @Test
    fun `decodeBitmap reuses the bitmap until the icon is deleted`() {
        val path = IconStorage.saveImage(context, sourceUriFor(32, 32))!!

        val first = IconStorage.decodeBitmap(path)
        assertTrue(first === IconStorage.decodeBitmap(path))

        IconStorage.delete(path)
        assertNull(IconStorage.decodeBitmap(path))
    }

    @Test
    fun `decodeBitmap returns null for a missing file`() {
        assertNull(IconStorage.decodeBitmap("/no/such/file.jpg"))
    }

    @Test
    fun `delete removes a saved icon file`() {
        val path = IconStorage.saveImage(context, sourceUriFor(32, 32))!!
        assertTrue(File(path).exists())

        IconStorage.delete(path)

        assertTrue(!File(path).exists())
    }

    @Test
    fun `delete is a no-op for an emoji string or a path outside station_icons`() {
        val outsideFile = File(context.cacheDir, "not_an_icon.jpg").apply { writeText("x") }

        IconStorage.delete("📻")
        IconStorage.delete(outsideFile.absolutePath)

        assertTrue(outsideFile.exists())
    }

    @Test
    fun `delete is a no-op for null`() {
        IconStorage.delete(null)
    }

    @Test
    fun `saveImage returns null for an unresolvable uri`() {
        val path = IconStorage.saveImage(context, Uri.parse("content://nonexistent/authority/1"))

        assertNull(path)
    }

    @Test
    fun `saveImageBytes persists downloaded bytes into app-private storage and it decodes back`() {
        val path = IconStorage.saveImageBytes(context, sourceBytesFor(64, 64))

        assertNotNull(path)
        assertTrue(IconStorage.isImagePath(path!!))
        assertTrue(File(path).exists())
        assertTrue(File(path).parentFile?.name == "station_icons")
        assertNotNull(IconStorage.decodeBitmap(path))
    }

    @Test
    fun `saveImageBytes downscales an oversized image to the max dimension`() {
        val path = IconStorage.saveImageBytes(context, sourceBytesFor(2048, 1024))

        val decoded = IconStorage.decodeBitmap(path!!)
        assertNotNull(decoded)
        assertTrue(decoded!!.width <= 512)
        assertTrue(decoded.height <= 512)
    }

    @Test
    fun `saveImageBytes returns null for garbage bytes instead of throwing`() {
        val path = IconStorage.saveImageBytes(context, byteArrayOf(1, 2, 3, 4))

        assertNull(path)
    }

    /** A minimal but spec-correct raw 32bpp `.ico` container - see IcoDecoderTest for the full parser coverage. */
    private fun icoBytesFor(
        width: Int,
        height: Int,
    ): ByteArray {
        fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())

        fun le32(v: Int) =
            byteArrayOf(
                (v and 0xFF).toByte(),
                ((v shr 8) and 0xFF).toByte(),
                ((v shr 16) and 0xFF).toByte(),
                ((v shr 24) and 0xFF).toByte(),
            )
        val rowStride = width * 4
        val colorData = ByteArray(rowStride * height) { -1 } // opaque white, BGRA
        val header =
            le32(40) + le32(width) + le32(height * 2) + le16(1) + le16(32) +
                le32(0) + le32(0) + le32(0) + le32(0) + le32(0) + le32(0)
        val image = header + colorData
        val dirHeader = le16(0) + le16(1) + le16(1)
        val entryHeader =
            byteArrayOf(width.toByte(), height.toByte(), 0, 0) + le16(1) + le16(32) + le32(image.size) + le32(22)
        return dirHeader + entryHeader + image
    }

    @Test
    fun `saveImageBytes returns null when the ico magic bytes are present but the container is malformed`() {
        // Passes IconStorage's own isIco() magic-bytes check but has no ICONDIRENTRY table for
        // IcoDecoder to parse, so IcoDecoder.decode() returns null - a different path than the
        // generic-garbage-bytes case above, which never even looks like an .ico.
        val path = IconStorage.saveImageBytes(context, byteArrayOf(0, 0, 1, 0))

        assertNull(path)
    }

    @Test
    fun `saveImageBytes decodes a raw ico favicon since BitmapFactory alone can't`() {
        val path = IconStorage.saveImageBytes(context, icoBytesFor(32, 32))

        assertNotNull(path)
        assertTrue(IconStorage.isImagePath(path!!))
        val decoded = IconStorage.decodeBitmap(path)
        assertNotNull(decoded)
        assertEquals(32, decoded!!.width)
    }

    private fun pngBytes(draw: (Bitmap) -> Unit): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.TRANSPARENT)
        draw(bitmap)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun `saveImageBytes mattes a transparent dark mark onto white`() {
        val bytes =
            pngBytes { bitmap ->
                Canvas(bitmap).drawCircle(16f, 16f, 6f, Paint().apply { color = Color.BLACK })
            }

        val decoded = IconStorage.decodeBitmap(IconStorage.saveImageBytes(context, bytes)!!)!!
        val corner = decoded.getPixel(0, 0)
        val center = decoded.getPixel(decoded.width / 2, decoded.height / 2)

        assertTrue(Color.red(corner) > 200 && Color.green(corner) > 200 && Color.blue(corner) > 200)
        assertTrue(Color.red(center) < 40 && Color.green(center) < 40 && Color.blue(center) < 40)
    }

    @Test
    fun `saveImageBytes leaves a transparent light mark on the black jpeg matte`() {
        val bytes =
            pngBytes { bitmap ->
                Canvas(bitmap).drawCircle(16f, 16f, 6f, Paint().apply { color = Color.WHITE })
            }

        val decoded = IconStorage.decodeBitmap(IconStorage.saveImageBytes(context, bytes)!!)!!
        val corner = decoded.getPixel(0, 0)
        val center = decoded.getPixel(decoded.width / 2, decoded.height / 2)

        assertTrue(Color.red(corner) < 40 && Color.green(corner) < 40 && Color.blue(corner) < 40)
        assertTrue(Color.red(center) > 200 && Color.green(center) > 200 && Color.blue(center) > 200)
    }

    @Test
    fun `saveImageBytes does not matte an opaque image`() {
        val bytes =
            pngBytes { bitmap ->
                bitmap.eraseColor(Color.RED)
            }

        val decoded = IconStorage.decodeBitmap(IconStorage.saveImageBytes(context, bytes)!!)!!
        val corner = decoded.getPixel(0, 0)

        assertTrue(Color.red(corner) > 200)
        assertTrue(Color.green(corner) < 40 && Color.blue(corner) < 40)
    }
}
