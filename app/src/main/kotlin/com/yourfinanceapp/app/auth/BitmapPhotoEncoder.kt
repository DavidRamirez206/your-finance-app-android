package com.yourfinanceapp.app.auth

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.auth.ProfilePhotos
import com.yourfinanceapp.rules.auth.Square
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the picked image and turns it into the stored photo (BR-AUT-011, ADR-0020, DEC-134):
 * - what the file is comes from its first bytes, and its size in pixels from its header, before any pixel
 *   is decoded: a file that declares a giant image is refused, never decoded;
 * - it is decoded reduced (never at full size) and in sRGB, so Display P3 photos keep their colors on
 *   every phone;
 * - the orientation its EXIF data gives is applied, because the stored photo carries no EXIF: no location,
 *   phone model or date leaves the device;
 * - the square the user placed in the circle (DEC-100) is cut, reduced to 512 × 512 and encoded as WebP,
 *   lowering the quality in steps until it weighs at most 1 MB. An animated image gives its first frame;
 *   transparency is kept.
 *
 * [open] gives a new stream of the file each time; nothing here throws: a file that cannot be read is an
 * answer.
 */
class BitmapPhotoEncoder(
    private val maxBytes: Int = ProfilePhotos.STORED_MAX_BYTES,
    private val open: () -> InputStream?,
) : PhotoEncoder {
    constructor(resolver: ContentResolver, uri: Uri) : this(open = { resolver.openInputStream(uri) })

    /** What the file is, as [ProfileEditor] needs it: null when it cannot be opened. Width and height are as shown, after its orientation. */
    suspend fun inspect(sizeBytes: Long): PhotoSource? = withContext(Dispatchers.IO) {
        safely {
            val header = open()?.use { stream -> ByteArray(ProfilePhotos.HEADER_BYTES).let { it.copyOf(maxOf(stream.read(it), 0)) } } ?: return@safely null
            val bounds = bounds()
            val turned = transposes(orientation())
            val width = if (turned) bounds.outHeight else bounds.outWidth
            val height = if (turned) bounds.outWidth else bounds.outHeight
            PhotoSource(ProfilePhotos.sniff(header), sizeBytes, width, height, header)
        }
    }

    /** A reduced, upright copy to place the photo in the circle (DEC-100); null when it cannot be read. */
    suspend fun preview(maxSide: Int = 1080): Bitmap? = withContext(Dispatchers.Default) {
        safely {
            val bounds = bounds()
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@safely null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB) }
            val decoded = open()?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@safely null
            upright(decoded, orientation())
        }
    }

    override suspend fun encode(square: Square): EncodedPhoto = withContext(Dispatchers.Default) {
        safely { encodeNow(square) } ?: EncodedPhoto.Refused("format")
    }

    private fun encodeNow(square: Square): EncodedPhoto {
        val bounds = bounds()
        val pixels = ProfilePhotos.checkPixels(bounds.outWidth, bounds.outHeight)
        if (pixels is RuleResult.Rejected) return EncodedPhoto.Refused(pixels.violation.detail)
        val orientation = orientation()
        val options = BitmapFactory.Options().apply {
            inSampleSize = ProfilePhotos.sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }
        val decoded = open()?.use { BitmapFactory.decodeStream(it, null, options) } ?: return EncodedPhoto.Refused("format")
        val upright = upright(decoded, orientation)
        // The square is in the pixels of the whole image as shown; the decoded one is smaller.
        val shownWidth = if (transposes(orientation)) bounds.outHeight else bounds.outWidth
        val factor = upright.width.toDouble() / shownWidth
        val side = (square.side * factor).toInt().coerceIn(1, minOf(upright.width, upright.height))
        val left = (square.left * factor).toInt().coerceIn(0, upright.width - side)
        val top = (square.top * factor).toInt().coerceIn(0, upright.height - side)
        val cropped = Bitmap.createBitmap(upright, left, top, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, ProfilePhotos.SIDE, ProfilePhotos.SIDE, true)
        for (quality in QUALITIES) {
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(webp(), quality, out)
                out.toByteArray()
            }
            if (bytes.size <= maxBytes) return EncodedPhoto.Done(bytes)
        }
        return EncodedPhoto.Refused("compression")
    }

    private fun bounds(): BitmapFactory.Options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        open()?.use { BitmapFactory.decodeStream(it, null, this) }
    }

    /** The EXIF orientation, or normal when the file has none or it cannot be read. */
    private fun orientation(): Int = try {
        open()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun transposes(orientation: Int) = orientation in setOf(
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_TRANSVERSE, ExifInterface.ORIENTATION_ROTATE_270,
    )

    private fun upright(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** Null when the file cannot be read or there is no memory for it: an answer, never a crash. */
    private inline fun <T> safely(block: () -> T?): T? = try {
        block()
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    @Suppress("DEPRECATION")
    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    companion object {
        /** Tried in order until the photo weighs at most 1 MB. */
        val QUALITIES = listOf(90, 75, 60, 45, 30)
    }
}
