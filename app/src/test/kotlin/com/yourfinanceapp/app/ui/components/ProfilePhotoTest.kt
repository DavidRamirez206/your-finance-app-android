package com.yourfinanceapp.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** DEC-134: a photo is downloaded once per version, and a bad download is never the last word. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ProfilePhotoTest : com.yourfinanceapp.app.support.SharedThingsTest() {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folder get() = File(context.cacheDir, "photos")
    private val pictures = MockWebServer()
    private var picture = photo()
    private val asked = mutableListOf<String>()
    private lateinit var photos: ApiClient

    private fun photo() = ByteArrayOutputStream().also { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Before
    fun serve() {
        pictures.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.path.orEmpty()
                return if (request.path == "/picture") MockResponse().setBody(Buffer().write(picture))
                else MockResponse().setBody("""{"url":"${pictures.url("/picture")}"}""")
            }
        }
        photos = ApiClient(OkHttpClient(), ApiEndpoint(pictures.url("/").toString().trimEnd('/')), { "token" }, clock)
        ProfilePhotos.forget()
        folder.deleteRecursively()
    }

    @After
    fun stop() = pictures.shutdown()

    private fun load(version: Int) = runBlocking { ProfilePhotos.load(context, photos, "u-1", version) }

    @Test
    fun `DEC-134 a photo is downloaded once, and a new version takes the place of the old one`() {
        assertNotNull(load(1))
        ProfilePhotos.forget()
        assertNotNull(load(1))
        assertEquals(listOf("/v1/users/u-1/photo", "/picture"), asked)
        assertNotNull(load(2))
        assertEquals(1, folder.listFiles()!!.size)
    }

    @Test
    fun `DEC-134 a photo that came broken is asked for again`() {
        picture = "half a picture".toByteArray()
        assertNull(load(1))
        picture = photo()
        assertNotNull(load(1))
        assertEquals(2, asked.count { it == "/picture" })
    }
}
