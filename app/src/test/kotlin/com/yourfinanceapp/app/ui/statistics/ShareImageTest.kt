package com.yourfinanceapp.app.ui.statistics

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.ui.common.ShareImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareImageTest {
    @Test
    fun `FR-XCT-004 a card is offered as a PNG lent read-only through the device's sharing options`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val chooser = ShareImage.intent(context, android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888), "Share as image")!!
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("image/png", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        @Suppress("DEPRECATION") val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("content", uri.scheme)
        assertEquals(ShareImage.authority(context), uri.authority)
        assertTrue(java.io.File(context.cacheDir, "shared/card.png").length() > 0)
    }
}
