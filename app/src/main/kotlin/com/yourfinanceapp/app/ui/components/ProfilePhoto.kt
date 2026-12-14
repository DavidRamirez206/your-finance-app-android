package com.yourfinanceapp.app.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.yourfinanceapp.app.auth.PhotoCache
import com.yourfinanceapp.app.core.net.ApiClient
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * DEC-134: a user's photo, read once per version. The server gives a link of a few minutes; the image is kept
 * on the device under its version's key, so a new photo never shows an old copy.
 */
object ProfilePhotos {
    private val memory = HashMap<String, ImageBitmap>()

    suspend fun load(context: android.content.Context, api: ApiClient, userId: String, version: Int?): ImageBitmap? {
        val key = PhotoCache.key(userId, version) ?: return null
        memory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "photos").apply { mkdirs() }
                val file = File(dir, key.replace(':', '_') + ".webp")
                if (!file.exists()) {
                    val answer = api.get("/v1/users/$userId/photo")
                    if (answer.code != 200) return@runCatching null
                    val url = Json.parseToJsonElement(answer.body).jsonObject.getValue("url").jsonPrimitive.content
                    val bytes = java.net.URL(url).openStream().use { it.readBytes() }
                    // Older versions of this user's photo go away.
                    dir.listFiles()?.filter { it.name.startsWith("profile-photo_${userId}_") }?.forEach { it.delete() }
                    file.writeBytes(bytes)
                }
                BitmapFactory.decodeFile(file.path)?.asImageBitmap()?.also { memory[key] = it }
            }.getOrNull()
        }
    }

    /** The photo just uploaded shows at once, without downloading it. */
    fun remember(userId: String, version: Int?, image: ImageBitmap) { PhotoCache.key(userId, version)?.let { memory[it] = image } }
}

/** The user's photo in a circle, or [fallback] (the profile icon) while there is none or it cannot be read. */
@Composable
fun ProfilePhoto(api: ApiClient?, userId: String, version: Int?, size: Dp, modifier: Modifier = Modifier, fallback: @Composable () -> Unit) {
    val context = LocalContext.current
    var image by remember(userId, version) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(userId, version, api) { image = if (api == null) null else ProfilePhotos.load(context, api, userId, version) }
    val shown = image
    if (shown != null) Image(shown, null, modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop) else fallback()
}
