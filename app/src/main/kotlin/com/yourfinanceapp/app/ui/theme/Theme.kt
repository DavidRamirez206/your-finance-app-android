package com.yourfinanceapp.app.ui.theme

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import com.yourfinanceapp.rules.settings.Appearance
import com.yourfinanceapp.rules.settings.AppearanceMode
import com.yourfinanceapp.rules.settings.DarkIconColors
import com.yourfinanceapp.rules.settings.Theme

/** What the theme depends on: the user's theme and mode, the "White text" option, and the phone's motion setting. */
@Immutable
data class ThemeChoice(
    val feminine: Boolean,
    val dark: Boolean,
    val whiteText: Boolean = false,
    val reduceMotion: Boolean = false,
    /** DEC-161: the colors of the feminine icons in dark mode. */
    val darkIconColors: DarkIconColors = DarkIconColors.DEFAULT,
) {
    companion object {
        /**
         * The theme from the user's preferences (FR-SET-001, FR-SET-002, DEC-160, DEC-161): "automatic", the
         * default (BR-SET-009), follows the phone's light or dark setting. Unknown codes take the defaults.
         */
        fun from(
            theme: String,
            appearanceMode: String,
            whiteText: Boolean,
            darkIconColors: String,
            systemDark: Boolean,
            reduceMotion: Boolean,
        ): ThemeChoice {
            val mode = AppearanceMode.entries.firstOrNull { it.code == appearanceMode } ?: Appearance.DEFAULT_MODE
            val dark = when (mode) {
                AppearanceMode.LIGHT -> false
                AppearanceMode.DARK -> true
                AppearanceMode.AUTOMATIC -> systemDark
            }
            return ThemeChoice(theme == Theme.FEMININE.code, dark, whiteText, reduceMotion, DarkIconColors.fromCode(darkIconColors))
        }
    }
}

/** Tokens beyond Material's: the colors of income, expense and transfer, and the playful accent. */
@Immutable
data class AppColors(
    val income: Color,
    val expense: Color,
    val transfer: Color,
    val accent: Color,
    val outlineSoft: Color,
    /** The silhouette and the decoration of the theme's icons (ADR-0035). */
    val icon: Color,
    val iconAccent: Color,
)

fun hex(value: String): Color = Color(0xFF000000 or Ink.parse(value).toLong())

/** Rounded shapes everywhere (DEC-160): fields 12, cards 16, sheets and pill buttons 24. */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp),
)

/** Spacing on a 4 dp grid. */
object Spacing {
    val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 24.dp; val xxl = 32.dp
}

private fun neutralScheme(dark: Boolean): ColorScheme = (if (!dark) {
    lightColorScheme(
        primary = hex("#00943e"), onPrimary = Color.White, secondary = hex("#0065d2"), onSecondary = Color.White,
        tertiary = hex("#f5a400"), onTertiary = Color.White, background = hex("#f5f6f8"), onBackground = hex("#1b1d21"),
        surface = Color.White, onSurface = hex("#1b1d21"), surfaceVariant = hex("#eceef1"), onSurfaceVariant = hex("#576574"),
        outline = hex("#b9bec4"), error = hex("#d73337"), onError = Color.White,
    )
} else {
    darkColorScheme(
        primary = hex("#00943e"), onPrimary = Color.White, secondary = hex("#0094ce"), onSecondary = Color.White,
        tertiary = hex("#f5a400"), onTertiary = Color.White, background = hex("#111316"), onBackground = hex("#eceef1"),
        surface = hex("#1a1d21"), onSurface = hex("#eceef1"), surfaceVariant = hex("#2f3338"), onSurfaceVariant = hex("#b9bec4"),
        outline = hex("#576574"), error = hex("#d73337"), onError = Color.White,
    )
}).containers(dark, container = if (dark) "#103d25" else "#d8f1e1", onContainer = if (dark) "#c9f0d7" else "#00391a")

private fun feminineScheme(dark: Boolean): ColorScheme = (if (!dark) {
    lightColorScheme(
        primary = hex("#c94f7c"), onPrimary = Color.White, secondary = hex("#bda8fc"), onSecondary = Color.Black,
        tertiary = hex("#f292d3"), onTertiary = Color.Black, background = hex("#fff7f9"), onBackground = hex("#3a2232"),
        surface = Color.White, onSurface = hex("#3a2232"), surfaceVariant = hex("#fbe8ef"), onSurfaceVariant = hex("#985593"),
        outline = hex("#f6a0c1"), error = hex("#c94f7c"), onError = Color.White,
    )
} else {
    darkColorScheme(
        primary = hex("#f292d3"), onPrimary = Color.Black, secondary = hex("#bda8fc"), onSecondary = Color.Black,
        tertiary = hex("#fda19a"), onTertiary = Color.Black, background = hex("#1b1418"), onBackground = hex("#f6e9ef"),
        surface = hex("#261b21"), onSurface = hex("#f6e9ef"), surfaceVariant = hex("#3a2a33"), onSurfaceVariant = hex("#d79df0"),
        outline = hex("#985593"), error = hex("#fda19a"), onError = Color.Black,
    )
}).containers(dark, container = if (dark) "#4a2a3d" else "#fbdce8", onContainer = if (dark) "#fbd3e9" else "#5a1f38")

/**
 * Material's container and surface-container roles in our colors, so no component falls back to Material's
 * default lavender (selected menu option, avatars, menus, dialogs, sheets).
 */
private fun ColorScheme.containers(dark: Boolean, container: String, onContainer: String): ColorScheme {
    val c = hex(container); val on = hex(onContainer)
    val levels = if (dark) listOf(background, surface, surface, surfaceVariant, surfaceVariant) else listOf(Color.White, Color.White, background, surfaceVariant, surfaceVariant)
    return copy(
        primaryContainer = c, onPrimaryContainer = on, secondaryContainer = c, onSecondaryContainer = on,
        tertiaryContainer = c, onTertiaryContainer = on,
        surfaceContainerLowest = levels[0], surfaceContainerLow = levels[1], surfaceContainer = levels[2],
        surfaceContainerHigh = levels[3], surfaceContainerHighest = levels[4], surfaceTint = primary,
        inverseSurface = onSurface, inverseOnSurface = surface,
    )
}

/** Feminine icons in dark mode: the pairs under review, all from the feminine palette (DEC-160). */
fun darkFeminineIconColors(colors: DarkIconColors): Pair<String, String> = when (colors) {
    DarkIconColors.ROSE_HONEY -> "#f6a0c1" to "#fbc77c"
    DarkIconColors.LILAC_HEAVEN -> "#d79df0" to "#85cff3"
    DarkIconColors.ORCHID_LAVENDER -> "#f292d3" to "#bda8fc"
}

private fun appColors(choice: ThemeChoice): AppColors = if (choice.feminine) {
    val (icon, iconAccent) = if (choice.dark) darkFeminineIconColors(choice.darkIconColors) else "#c94f7c" to "#f292d3"
    AppColors(hex("#8fe1a1"), hex("#fda19a"), hex("#8cbaf7"), hex("#f292d3"), if (choice.dark) hex("#3a2a33") else hex("#fbe8ef"), hex(icon), hex(iconAccent))
} else {
    val icon = if (choice.dark) "#eceef1" else "#00943e"
    AppColors(hex("#00943e"), hex("#d73337"), hex("#0065d2"), hex("#f5a400"), if (choice.dark) hex("#2f3338") else hex("#eceef1"), hex(icon), hex(icon))
}

val LocalThemeChoice = staticCompositionLocalOf { ThemeChoice(feminine = false, dark = false) }
val LocalAppColors = staticCompositionLocalOf { appColors(ThemeChoice(feminine = false, dark = false)) }

/** Whether the phone asks to remove animations (ADR-0033): motion becomes instant. */
@Composable
fun systemReducesMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return runCatching { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
}

/** The app's theme (ADR-0032): Material 3 with our colors, type and shapes; nothing of Material's defaults shows. */
@Composable
fun AppTheme(choice: ThemeChoice, content: @Composable () -> Unit) {
    val scheme = if (choice.feminine) feminineScheme(choice.dark) else neutralScheme(choice.dark)
    // The status and navigation bars draw dark icons on a light theme and light ones on a dark theme.
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !choice.dark
                isAppearanceLightNavigationBars = !choice.dark
            }
        }
    }
    CompositionLocalProvider(LocalThemeChoice provides choice, LocalAppColors provides appColors(choice)) {
        MaterialTheme(colorScheme = animated(scheme, choice.reduceMotion), typography = AppTypography, shapes = AppShapes, content = content)
    }
}

/** A change of theme or mode fades the main colors in 300 ms instead of jumping (ADR-0033); instant with reduced motion. */
@Composable
private fun animated(target: ColorScheme, reduce: Boolean): ColorScheme {
    val spec = if (reduce) snap<Color>() else tween(300)
    @Composable fun Color.fade(label: String) = animateColorAsState(this, spec, label = label).value
    return target.copy(
        primary = target.primary.fade("primary"), onPrimary = target.onPrimary.fade("onPrimary"),
        background = target.background.fade("background"), onBackground = target.onBackground.fade("onBackground"),
        surface = target.surface.fade("surface"), onSurface = target.onSurface.fade("onSurface"),
        surfaceVariant = target.surfaceVariant.fade("surfaceVariant"), onSurfaceVariant = target.onSurfaceVariant.fade("onSurfaceVariant"),
        outline = target.outline.fade("outline"),
    )
}
