package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.theme.Spacing

/** FR-ACC-003: a color written as its code, hexadecimal or by its red, green and blue. */
object ColorCodes {
    const val HEX_DIGITS = 6
    val CHANNEL = 0..255

    /** What is kept of a typed or pasted hexadecimal code: its first six digits, without "#". */
    fun cleanHex(typed: String): String = typed.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.take(HEX_DIGITS).uppercase()

    /** "#RRGGBB" of a complete code, or null while digits are missing. */
    fun ofHex(text: String): String? = text.takeIf { it.length == HEX_DIGITS }?.let { "#$it" }

    /** "#RRGGBB" of red, green and blue, or null while one is missing or above 255. */
    fun ofRgb(channels: List<String>): String? {
        val values = channels.map { it.toIntOrNull()?.takeIf { v -> v in CHANNEL } ?: return null }
        return "#" + values.joinToString("") { "%02X".format(java.util.Locale.ROOT, it) }
    }

    /** Red, green and blue of "#RRGGBB". */
    fun channels(color: String): List<String> = color.removePrefix("#").chunked(2).map { it.toInt(16).toString() }
}

/** UI-ACC-003: the code of the color, typed in the way the user has it. What is incomplete changes nothing yet. */
@Composable
internal fun ColorCode(selected: String, onSelect: (String) -> Unit) {
    var rgb by rememberSaveable { mutableStateOf(false) }
    var hex by rememberSaveable { mutableStateOf(ColorCodes.cleanHex(selected)) }
    var channels by rememberSaveable { mutableStateOf(ColorCodes.channels(selected)) }
    // What is typed stays as it is; the fields follow the color only when it was chosen in another way.
    var given by rememberSaveable { mutableStateOf(selected) }
    if (!selected.equals(given, ignoreCase = true)) {
        given = selected; hex = ColorCodes.cleanHex(selected); channels = ColorCodes.channels(selected)
    }
    fun give(color: String) { given = color; onSelect(color) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.color_code), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            AppChip(stringResource(R.string.color_hex), !rgb, { hex = ColorCodes.cleanHex(selected); rgb = false }, Modifier.testTag("color-as-hex"))
            AppChip(stringResource(R.string.color_rgb), rgb, { channels = ColorCodes.channels(selected); rgb = true }, Modifier.testTag("color-as-rgb"))
        }
        if (!rgb) {
            AppTextField(
                hex, { typed -> hex = ColorCodes.cleanHex(typed); ColorCodes.ofHex(hex)?.let(::give) }, stringResource(R.string.color_hex), Modifier.testTag("color-hex"),
                keyboard = KeyboardType.Ascii, hint = stringResource(R.string.color_hex_hint), error = if (ColorCodes.ofHex(hex) == null) stringResource(R.string.color_hex_short) else null,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(R.string.color_red, R.string.color_green, R.string.color_blue).forEachIndexed { i, label ->
                    val wrong = channels[i].toIntOrNull()?.let { it in ColorCodes.CHANNEL } != true
                    AppTextField(
                        channels[i], { typed -> channels = channels.toMutableList().also { it[i] = typed.filter(Char::isDigit).take(3) }; ColorCodes.ofRgb(channels)?.let(::give) },
                        stringResource(label), Modifier.weight(1f).testTag("color-rgb-$i"), keyboard = KeyboardType.Number, error = if (wrong) stringResource(R.string.color_channel) else null,
                    )
                }
            }
        }
    }
}
