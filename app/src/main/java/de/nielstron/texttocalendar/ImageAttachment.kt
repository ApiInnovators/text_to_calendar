package de.nielstron.texttocalendar

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.sqrt

private const val MAX_UPLOAD_LENGTH = 300_000
private const val UPLOAD_DIMENSION = 1600
private const val PREVIEW_DIMENSION = 4096
private const val PREVIEW_PIXELS = 6_000_000

internal class ImageAttachment(val bitmap: Bitmap, private val format: Bitmap.CompressFormat) {
    suspend fun dataUrl(): String = encode(bitmap, UPLOAD_DIMENSION, intArrayOf(86, 78, 68))

    suspend fun detailDataUrl(region: ImageRegion): String? {
        val left = region.left * bitmap.width / IMAGE_COORDINATE_MAX
        val top = region.top * bitmap.height / IMAGE_COORDINATE_MAX
        val right = (region.right * bitmap.width + IMAGE_COORDINATE_MAX - 1) / IMAGE_COORDINATE_MAX
        val bottom = (region.bottom * bitmap.height + IMAGE_COORDINATE_MAX - 1) / IMAGE_COORDINATE_MAX
        if (right - left < 2 || bottom - top < 2) return null
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        return try {
            encode(crop, PREVIEW_DIMENSION, intArrayOf(94, 86, 76))
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }

    private suspend fun encode(source: Bitmap, maxDimension: Int, qualities: IntArray): String {
        val coroutine = currentCoroutineContext()
        val buffer = ByteArrayOutputStream()
        fun tryEncoding(candidate: Bitmap, codec: Bitmap.CompressFormat, quality: Int): String? {
            coroutine.ensureActive()
            buffer.reset()
            check(candidate.compress(codec, quality, buffer))
            val prefix = if (codec == Bitmap.CompressFormat.PNG) "data:image/png;base64," else "data:image/jpeg;base64,"
            val base64Length = 4 * ((buffer.size() + 2) / 3)
            if (prefix.length + base64Length > MAX_UPLOAD_LENGTH) return null
            return prefix + Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP)
        }

        val sourceEdge = maxOf(source.width, source.height)
        var edge = minOf(sourceEdge, maxDimension)
        var usePng = format == Bitmap.CompressFormat.PNG
        var checkedTransparency = false
        while (true) {
            val upload = if (edge == sourceEdge) source else Bitmap.createScaledBitmap(
                source, (source.width * edge / sourceEdge).coerceAtLeast(1),
                (source.height * edge / sourceEdge).coerceAtLeast(1), true,
            )
            try {
                if (usePng) {
                    tryEncoding(upload, Bitmap.CompressFormat.PNG, 100)?.let { return it }
                    if (!checkedTransparency) {
                        // Keep real transparency. Opaque screenshots can use JPEG if PNG is too large.
                        usePng = upload.containsTransparency()
                        checkedTransparency = true
                    }
                }
                if (!usePng) {
                    for (quality in qualities) {
                        tryEncoding(upload, Bitmap.CompressFormat.JPEG, quality)?.let { return it }
                    }
                }
            } finally {
                if (upload !== source) upload.recycle()
            }
            check(edge > 1) { "Could not encode the image within the upload limit." }
            edge = (edge * 0.82).toInt().coerceAtLeast(1)
        }
    }
}

private fun Bitmap.containsTransparency(): Boolean {
    if (!hasAlpha()) return false
    val row = IntArray(width)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        if (row.any { it ushr 24 != 0xff }) return true
    }
    return false
}

internal suspend fun readImageAttachment(context: Context, uri: Uri): ImageAttachment = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            return@withContext decodeWithImageDecoder(resolver, uri)
        } catch (_: IOException) {
            // Some content providers and formats only work through a stream.
        }
    }
    decodeWithBitmapFactory(resolver, uri)
}

private fun attachment(bitmap: Bitmap, mimeType: String?): ImageAttachment {
    val format = if (mimeType == "image/png" || bitmap.hasAlpha()) {
        Bitmap.CompressFormat.PNG
    } else Bitmap.CompressFormat.JPEG
    return ImageAttachment(bitmap, format)
}

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeWithImageDecoder(resolver: ContentResolver, uri: Uri): ImageAttachment {
    var mimeType: String? = null
    // Use the same bounded software/sRGB decode strategy as Brushkin's static image import.
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        mimeType = info.mimeType
        val width = info.size.width
        val height = info.size.height
        val scale = maxOf(maxOf(width, height).toDouble() / PREVIEW_DIMENSION,
            sqrt(width.toDouble() * height / PREVIEW_PIXELS))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        if (scale > 1) {
            decoder.setTargetSize((width / scale).toInt().coerceAtLeast(1),
                (height / scale).toInt().coerceAtLeast(1))
        }
    }
    return attachment(bitmap, mimeType)
}

private fun decodeWithBitmapFactory(resolver: ContentResolver, uri: Uri): ImageAttachment {
    fun openImage() = requireNotNull(resolver.openInputStream(uri))
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openImage().use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > PREVIEW_DIMENSION ||
        (options.outWidth.toLong() / options.inSampleSize) *
        (options.outHeight.toLong() / options.inSampleSize) > PREVIEW_PIXELS) {
        options.inSampleSize *= 2
    }
    val bitmap = openImage().use { requireNotNull(BitmapFactory.decodeStream(it, null, options)) }
    val exif = openImage().use { ExifInterface(it) }
    val transform = Matrix().apply {
        if (exif.isFlipped) setScale(-1f, 1f)
        postRotate(exif.rotationDegrees.toFloat())
    }
    val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
    if (oriented !== bitmap) bitmap.recycle()
    return attachment(oriented, options.outMimeType)
}
