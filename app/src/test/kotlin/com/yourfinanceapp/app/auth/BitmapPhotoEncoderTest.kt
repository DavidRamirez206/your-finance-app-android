package com.yourfinanceapp.app.auth

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.auth.ProfilePhotos
import com.yourfinanceapp.rules.auth.Square
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The photo pipeline on real image files (src/test/resources/photos), decoded and encoded by the platform's
 * own graphics code. The JPEG files show a 600 × 400 white picture with a red block in its top-left corner
 * when their orientation is applied, and carry GPS coordinates and the phone model in their EXIF data.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BitmapPhotoEncoderTest {
    private fun file(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/photos/$name")) { name }.use { it.readBytes() }

    private fun encoder(bytes: ByteArray, maxBytes: Int = ProfilePhotos.STORED_MAX_BYTES) = BitmapPhotoEncoder(maxBytes) { ByteArrayInputStream(bytes) }

    private fun encoded(bytes: ByteArray, square: Square): ByteArray =
        assertIs<EncodedPhoto.Done>(runBlocking { encoder(bytes).encode(square) }).webp

    private fun pixels(webp: ByteArray): Bitmap = BitmapFactory.decodeByteArray(webp, 0, webp.size)

    private fun near(expected: Int, actual: Int, tolerance: Int = 40) =
        abs(Color.red(expected) - Color.red(actual)) <= tolerance && abs(Color.green(expected) - Color.green(actual)) <= tolerance &&
            abs(Color.blue(expected) - Color.blue(actual)) <= tolerance

    private fun contains(bytes: ByteArray, text: String) = String(bytes, Charsets.ISO_8859_1).contains(text)

    @Test
    fun `AC-AUT-014-14 the uploaded photo carries no location, phone model or other metadata`() {
        val source = file("orientation_1.jpg")
        assertTrue(contains(source, "PhoneModel X") && contains(source, "Exif"))
        val webp = encoded(source, Square(0, 0, 400))
        assertIs<RuleResult.Ok<*>>(ProfilePhotos.checkStored(webp))
        val chunks = assertNotNull(ProfilePhotos.chunks(webp))
        // A color profile (ICCP) may be there: it describes sRGB, nothing about the person or the phone.
        assertTrue(chunks.none { it == "EXIF" || it == "XMP " }, chunks.toString())
        assertFalse(contains(webp, "PhoneModel") || contains(webp, "Exif") || contains(webp, "GPS"))
        // AC-AUT-014-13: far below the limit of 1 MB.
        assertTrue(webp.size < 200_000, "size ${webp.size}")
    }

    @Test
    fun `AC-AUT-014-15 photos stored lying down, upside down or mirrored come out upright`() = runBlocking {
        for (orientation in listOf(1, 3, 6, 8, 2)) {
            val source = file("orientation_$orientation.jpg")
            val seen = assertNotNull(encoder(source).inspect(source.size.toLong()))
            assertEquals(600 to 400, seen.width to seen.height, "orientation $orientation")
            assertEquals("image/jpeg", seen.mimeType)
            val photo = pixels(encoded(source, Square(0, 0, 400)))
            assertEquals(512 to 512, photo.width to photo.height)
            assertTrue(near(Color.RED, photo.getPixel(40, 40)), "top-left of $orientation is ${Integer.toHexString(photo.getPixel(40, 40))}")
            assertTrue(near(Color.WHITE, photo.getPixel(470, 40)), "top-right of $orientation")
            assertTrue(near(Color.WHITE, photo.getPixel(40, 470)), "bottom-left of $orientation")
            assertTrue(near(Color.WHITE, photo.getPixel(470, 470)), "bottom-right of $orientation")
        }
    }

    @Test
    fun `AC-AUT-014-10 a small file that declares 30000 by 30000 pixels is refused without decoding it`() = runBlocking {
        val giant = file("giant.png")
        assertTrue(giant.size < 100)
        val seen = assertNotNull(encoder(giant).inspect(giant.size.toLong()))
        assertEquals(30_000 to 30_000, seen.width to seen.height)
        assertEquals(EncodedPhoto.Refused("pixels"), encoder(giant).encode(Square(0, 0, 30_000)))
    }

    @Test
    fun `AC-AUT-014-10 a large photo is decoded reduced and the chosen square still lands where the user put it`() = runBlocking {
        // 2400 × 1800, white, with its right quarter red: decoded at half size.
        val big = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (x in 1800 until 2400) for (y in 0 until 1800 step 1) setPixel(x, y, Color.RED)
        }
        val jpeg = ByteArrayOutputStream().also { big.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        assertEquals(2, ProfilePhotos.sampleSize(2400, 1800))
        // The square dragged to the right edge: its right third is the red quarter.
        val photo = pixels(encoded(jpeg, ProfilePhotos.crop(2400, 1800, 600, 0)))
        assertTrue(near(Color.WHITE, photo.getPixel(60, 256)))
        assertTrue(near(Color.RED, photo.getPixel(450, 256)))
        // A square outside the image is brought back inside, never an error.
        assertTrue(encoder(jpeg).encode(Square(5000, 5000, 9000)) is EncodedPhoto.Done)
    }

    @Test
    fun `AC-AUT-014-16 transparency is kept`() {
        val photo = pixels(encoded(file("alpha.png"), Square(0, 0, 600)))
        assertTrue(photo.hasAlpha())
        assertEquals(255, Color.alpha(photo.getPixel(100, 256)))
        assertTrue(near(Color.BLUE, photo.getPixel(100, 256)))
        assertEquals(0, Color.alpha(photo.getPixel(400, 256)))
    }

    @Test
    fun `AC-AUT-014-17 an animated image gives its first frame, as a still photo`() {
        for (name in listOf("animated.webp", "animated.png")) {
            val webp = encoded(file(name), Square(0, 0, 600))
            assertIs<RuleResult.Ok<*>>(ProfilePhotos.checkStored(webp), name)
            assertTrue(near(Color.RED, pixels(webp).getPixel(256, 256)), name)
        }
        // The animated file itself is what the server refuses.
        assertEquals(true, ProfilePhotos.chunks(file("animated.webp"))?.contains("ANIM"))
    }

    @Test
    fun `AC-AUT-014-18 a Display P3 photo is stored in sRGB`() {
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val picture = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888, false, p3)
        val color = Color.valueOf(0.9f, 0.3f, 0.2f, 1f, p3)
        picture.eraseColor(color.pack())
        val png = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val expected = color.convert(ColorSpace.get(ColorSpace.Named.SRGB)).toArgb()
        val raw = Color.argb(255, (0.9f * 255).toInt(), (0.3f * 255).toInt(), (0.2f * 255).toInt())
        val webp = encoded(png, Square(0, 0, 600))
        val stored = pixels(webp).getPixel(256, 256)
        assertTrue(near(expected, stored, tolerance = 8), "expected ${Integer.toHexString(expected)} stored ${Integer.toHexString(stored)}")
        assertFalse(near(raw, stored, tolerance = 8), "the P3 numbers were kept as if they were sRGB")
        // The source says Display P3; what is stored does not.
        assertEquals(p3, BitmapFactory.decodeByteArray(png, 0, png.size).colorSpace)
        assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), pixels(webp).colorSpace)
        assertFalse(contains(webp, "Display P3") || contains(webp, "P3"))
    }

    @Test
    fun `AC-AUT-014-07 a page renamed to jpg is not a picture`() = runBlocking {
        val page = file("page.jpg")
        val seen = assertNotNull(encoder(page).inspect(page.size.toLong()))
        assertNull(seen.mimeType)
        assertEquals("content", assertIs<RuleResult.Rejected>(ProfilePhotos.checkSource(seen.sizeBytes, 34, seen.header)).violation.detail)
        assertEquals(EncodedPhoto.Refused("content"), encoder(page).encode(Square(0, 0, 10)))
    }

    @Test
    fun `AC-AUT-014-13 the quality goes down in steps until the photo fits, and says so when it cannot`() = runBlocking {
        // Noise does not compress: the worst case for the encoder.
        val random = java.util.Random(7)
        val noise = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
            val values = IntArray(512 * 512) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }
            setPixels(values, 0, 512, 0, 0, 512, 512)
        }
        val png = ByteArrayOutputStream().also { noise.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val best = encoded(png, Square(0, 0, 512))
        assertTrue(best.size < ProfilePhotos.STORED_MAX_BYTES)
        // With a limit just under the best quality's size, a lower quality is used.
        val lower = assertIs<EncodedPhoto.Done>(encoder(png, maxBytes = best.size - 1).encode(Square(0, 0, 512))).webp
        assertTrue(lower.size < best.size)
        assertEquals(EncodedPhoto.Refused("compression"), encoder(png, maxBytes = 100).encode(Square(0, 0, 512)))
    }

    @Test
    fun `NFR-REL-002 a file that cannot be opened or read is an answer, never a crash`() = runBlocking {
        val missing = BitmapPhotoEncoder { null }
        assertNull(missing.inspect(10))
        assertEquals(EncodedPhoto.Refused("content"), missing.encode(Square(0, 0, 10)))
        val broken = BitmapPhotoEncoder { throw IOException("gone") }
        assertNull(broken.inspect(10))
        assertEquals(EncodedPhoto.Refused("format"), broken.encode(Square(0, 0, 10)))
        val noMemory = BitmapPhotoEncoder { throw OutOfMemoryError() }
        assertEquals(EncodedPhoto.Refused("format"), noMemory.encode(Square(0, 0, 10)))
        // A JPEG cut in half: its size is known, its pixels are not all there.
        val half = file("orientation_1.jpg").let { it.copyOf(it.size / 3) }
        assertTrue(encoder(half).encode(Square(0, 0, 400)).let { it is EncodedPhoto.Done || it == EncodedPhoto.Refused("format") })
    }
}
