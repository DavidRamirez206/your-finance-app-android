package com.yourfinanceapp.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.LocalAppColors
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.rules.icon.IconCatalog

/** The drawables of one icon key in one theme: the silhouette and, for a feminine icon, its decoration. */
data class IconLayers(val base: Int, val accent: Int?)

/** BR-XCT-015, ADR-0035: icons are found by key; a feminine icon not drawn yet shows its neutral version. */
object IconResources {
    @SuppressLint("DiscouragedApi")
    private fun id(context: Context, name: String): Int = context.resources.getIdentifier(name, "drawable", context.packageName)

    fun layers(context: Context, key: String, feminine: Boolean): IconLayers? {
        val neutral = id(context, IconCatalog.resourceName(key, feminine = false)).takeIf { it != 0 } ?: return null
        if (!feminine) return IconLayers(neutral, null)
        val base = id(context, IconCatalog.resourceName(key, feminine = true)).takeIf { it != 0 } ?: return IconLayers(neutral, null)
        return IconLayers(base, id(context, IconCatalog.resourceName(key, feminine = true) + ACCENT).takeIf { it != 0 })
    }

    const val ACCENT = "_accent"
}

/**
 * An icon of the catalog in the current theme. [tint] is the theme's color or the one the user chose; the
 * decoration of a feminine icon takes the theme's accent. An unknown key draws nothing.
 */
@Composable
fun AppIcon(
    key: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    accent: Color = LocalAppColors.current.accent,
) {
    val context = LocalContext.current
    val feminine = LocalThemeChoice.current.feminine
    val layers = remember(key, feminine) { IconResources.layers(context, key, feminine) } ?: return
    Box(modifier.size(size)) {
        Icon(painterResource(layers.base), contentDescription, Modifier.size(size), tint = tint)
        layers.accent?.let { Icon(painterResource(it), null, Modifier.size(size), tint = accent) }
    }
}
