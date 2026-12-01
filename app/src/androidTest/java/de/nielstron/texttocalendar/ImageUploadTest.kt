package de.nielstron.texttocalendar

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

class ImageUploadTest {
    @Test
    fun largePhotoFitsInsideTheUploadBudget() = runBlocking {
        val random = Random(17)
        val bitmap = Bitmap.createBitmap(
            IntArray(2400 * 1600) { random.nextInt() or (0xff shl 24) },
            2400, 1600, Bitmap.Config.ARGB_8888,
        ).apply { setHasAlpha(false) }
        try {
            val url = ImageAttachment(bitmap, Bitmap.CompressFormat.JPEG).dataUrl()
            assertTrue("Image data URL is ${url.length} bytes", url.length <= 300_000)
            val upload = decode(url)
            try {
                assertTrue(upload.width in 800..2400)
                assertTrue(abs(upload.width.toDouble() / upload.height - 1.5) < 0.01)
                assertEquals(2400, bitmap.width)
            } finally {
                upload.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun smallTransparentImageStaysLossless() = runBlocking {
        val bitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
        try {
            bitmap.setPixel(20, 20, Color.RED)
            val url = ImageAttachment(bitmap, Bitmap.CompressFormat.PNG).dataUrl()
            assertTrue(url.startsWith("data:image/png;base64,"))
            val upload = decode(url)
            try {
                assertEquals(bitmap.width, upload.width)
                assertEquals(bitmap.height, upload.height)
                assertEquals(Color.TRANSPARENT, upload.getPixel(0, 0))
                assertEquals(Color.RED, upload.getPixel(20, 20))
            } finally {
                upload.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun detailCropUsesTheOrientedSourcePixels() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File.createTempFile("orientation-", ".jpg", directory)
        val source = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until source.height) {
                val colors = IntArray(source.width) { x -> if (x < 200) Color.RED else Color.BLUE }
                source.setPixels(colors, 0, source.width, 0, y, source.width, 1)
            }
            file.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 96, it) }
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.camera", file)
            val attachment = readImageAttachment(context, uri)
            try {
                assertEquals(200, attachment.bitmap.width)
                assertEquals(400, attachment.bitmap.height)
                val cropUrl = requireNotNull(attachment.detailDataUrl(ImageRegion(250, 575, 750, 825)))
                assertTrue(cropUrl.length <= 300_000)
                val crop = decode(cropUrl)
                try {
                    assertEquals(100, crop.width)
                    assertEquals(100, crop.height)
                    assertTrue(Color.blue(crop.getPixel(50, 50)) > 200)
                    assertTrue(Color.red(crop.getPixel(50, 50)) < 35)
                } finally {
                    crop.recycle()
                }
                assertEquals(400, attachment.bitmap.height)
            } finally {
                attachment.bitmap.recycle()
            }
        } finally {
            source.recycle()
            file.delete()
        }
    }

    private fun decode(dataUrl: String): Bitmap {
        val bytes = Base64.decode(dataUrl.substringAfter(','), Base64.DEFAULT)
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }
}
