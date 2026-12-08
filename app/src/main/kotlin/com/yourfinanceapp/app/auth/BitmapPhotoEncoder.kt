package com.yourfinanceapp.app.auth

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.yourfinanceapp.rules.auth.ProfilePhotos
import com.yourfinanceapp.rules.auth.Square
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the picked image, keeps the square the user placed in the circle (DEC-100) and stores it as a
 * 512 × 512 WebP of at most 1 MB, lowering the quality until it fits (ADR-0020). HEIC is read through
 * the platform decoder, from Android 9 (DEC-099).
 */
class BitmapPhotoEncoder(private val resolver: ContentResolver, private val uri: Uri) : PhotoEncoder {
    override suspend fun encode(square: Square): ByteArray? = withContext(Dispatchers.Default) {
        try {
            val full = decode() ?: return@withContext null
            val cropped = Bitmap.createBitmap(full, square.left, square.top, square.side, square.side)
            val scaled = Bitmap.createScaledBitmap(cropped, ProfilePhotos.SIDE, ProfilePhotos.SIDE, true)
            var quality = 90
            while (quality >= 30) {
                val bytes = ByteArrayOutputStream().use { out ->
                    scaled.compress(webp(), quality, out)
                    out.toByteArray()
                }
                if (bytes.size <= ProfilePhotos.STORED_MAX_BYTES) return@withContext bytes
                quality -= 15
            }
            null
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun decode(): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }

    @Suppress("DEPRECATION")
    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
}
