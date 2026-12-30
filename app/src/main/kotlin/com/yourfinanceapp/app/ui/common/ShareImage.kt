package com.yourfinanceapp.app.ui.common

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * FR-XCT-004: shares [image] through any sharing option of the device. The picture is drawn by the app
 * (UI-XCT), written as PNG in a private cache folder and lent read-only to the chosen app.
 */
object ShareImage {
    private const val FOLDER = com.yourfinanceapp.app.auth.DeviceAccountTraces.SHARED

    fun authority(context: Context) = "${context.packageName}.files"

    /** Writes the picture and returns the intent that offers it; null when it cannot be written. */
    suspend fun intent(context: Context, image: Bitmap, title: String): Intent? = withContext(Dispatchers.IO) {
        runCatching {
            val folder = File(context.cacheDir, FOLDER).apply { mkdirs() }
            // One picture at a time: the previous one is replaced, so the cache never grows.
            val file = File(folder, "card.png")
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(context, authority(context), file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(title, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }.getOrNull()
    }
}
