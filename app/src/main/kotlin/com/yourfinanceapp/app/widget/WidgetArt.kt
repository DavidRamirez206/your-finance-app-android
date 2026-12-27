package com.yourfinanceapp.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.yourfinanceapp.app.ui.components.IconResources
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.appColors
import com.yourfinanceapp.app.ui.theme.schemeOf
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import kotlin.math.roundToInt

/** The colors of the theme in use, as the widgets need them. */
class WidgetColors(choice: ThemeChoice) {
    private val scheme = schemeOf(choice)
    private val app = appColors(choice)
    val feminine = choice.feminine
    val card = scheme.surface.toArgb()
    val text = scheme.onSurface.toArgb()
    val soft = scheme.onSurfaceVariant.toArgb()
    val track = app.outlineSoft.toArgb()
    val primary = scheme.primary.toArgb()
    val income = app.income.toArgb()
    val expense = app.expense.toArgb()
    val transfer = app.transfer.toArgb()
    val icon = app.icon.toArgb()
    val iconAccent = app.iconAccent.toArgb()

    /** [color] for a figure, or the color of the texts when it would not be read on the card: the color stays in its bar and its icon. */
    fun figure(color: Int): Int = if (ColorUtils.calculateContrast(color, card) >= READABLE) color else text

    private companion object { const val READABLE = 3.5 }
}

/** [color] with little strength, for what goes behind an icon. */
fun faint(color: Int): Int = (color and 0x00FFFFFF) or (0x29 shl 24)

/**
 * What the platform's widget views cannot draw in the colors of the theme (ADR-0041): icons with their two layers,
 * rounded bars and rings, as pictures of the exact size they take.
 */
class WidgetArt(private val context: Context, private val colors: WidgetColors) {
    private val density = context.resources.displayMetrics.density
    private fun px(dp: Float): Int = (dp * density).roundToInt().coerceAtLeast(1)
    private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }

    /** An icon by its key; [disc] is the color of the circle behind it. */
    fun icon(key: String, tint: Int, sizeDp: Float = 24f, disc: Int? = null): Bitmap {
        val size = px(sizeDp)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        disc?.let { canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint(it)) }
        val inset = if (disc == null) 0 else size / 4
        val layers = IconResources.layers(context, key, colors.feminine) ?: return bitmap
        listOfNotNull(layers.base to tint, layers.accent?.to(colors.iconAccent)).forEach { (layer, color) ->
            context.getDrawable(layer)?.mutate()?.apply { setTint(color); setBounds(inset, inset, size - inset, size - inset); draw(canvas) }
        }
        return bitmap
    }

    /** A rounded bar filled up to [fraction]; null while its figure is hidden, which leaves it empty. */
    fun bar(widthDp: Float, heightDp: Float, fraction: Float?, fill: Int): Bitmap {
        val width = px(widthDp); val height = px(heightDp)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val round = height / 2f
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), round, round, paint(colors.track))
        val part = (fraction ?: 0f).coerceIn(0f, 1f)
        // Anything above zero is seen, at least as a dot.
        if (part > 0f) canvas.drawRoundRect(RectF(0f, 0f, (width * part).coerceAtLeast(height.toFloat()), height.toFloat()), round, round, paint(fill))
        return bitmap
    }

    /** A ring filled up to [fraction], from the top and clockwise. */
    fun ring(sizeDp: Float, fraction: Float?, fill: Int): Bitmap {
        val size = px(sizeDp)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = size * 0.1f
        val box = RectF(stroke / 2, stroke / 2, size - stroke / 2, size - stroke / 2)
        fun line(color: Int) = paint(color).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
        canvas.drawOval(box, line(colors.track))
        val part = (fraction ?: 0f).coerceIn(0f, 1f)
        if (part > 0f) canvas.drawArc(box, -90f, 360f * part, false, line(fill))
        return bitmap
    }

    /** The arrow to the previous ([by] below zero) or the next one. */
    fun chevron(by: Int, color: Int): Bitmap {
        val size = px(24f)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val line = paint(color).apply { style = Paint.Style.STROKE; strokeWidth = size * 0.1f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val tip = if (by < 0) 0.38f else 0.62f
        Canvas(bitmap).drawPath(Path().apply { moveTo(size * (1 - tip), size * 0.25f); lineTo(size * tip, size * 0.5f); lineTo(size * (1 - tip), size * 0.75f) }, line)
        return bitmap
    }
}
