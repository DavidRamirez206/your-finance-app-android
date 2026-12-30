package com.yourfinanceapp.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.darkFeminineIconColors
import com.yourfinanceapp.app.ui.theme.hex
import com.yourfinanceapp.rules.settings.DarkIconColors
import com.yourfinanceapp.rules.settings.Theme

/**
 * FR-SET-002, DEC-181, DEC-243: the neutral or the feminine theme and, with the feminine one, its three variants
 * and, in dark mode, white or black texts. It applies at once (BR-XCT-010).
 */
@Composable
fun FeminineThemeCard(
    feminine: Boolean, dark: Boolean, variant: DarkIconColors, whiteText: Boolean,
    onFeminine: (Boolean) -> Unit, onVariant: (DarkIconColors) -> Unit, onWhiteText: (Boolean) -> Unit,
) {
    AppCard(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.menu_feminine_theme), feminine, onFeminine, Modifier.testTag("switch-feminine"), description = stringResource(R.string.set_feminine_hint))
        // DEC-181: the variant colors the whole feminine theme, light or dark.
        if (feminine) {
            Text(stringResource(R.string.set_variant), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = Spacing.s))
            // One full-width option per variant, with its two colors, so the long names never wrap unevenly.
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(DarkIconColors.ROSE_HONEY to R.string.set_variant_rose_honey, DarkIconColors.LILAC_HEAVEN to R.string.set_variant_lilac_heaven,
                    DarkIconColors.ORCHID_LAVENDER to R.string.set_variant_orchid_lavender).forEach { (v, label) ->
                    VariantOption(stringResource(label), darkFeminineIconColors(v), variant == v, { if (variant != v) onVariant(v) }, Modifier.testTag("variant-${v.code}"))
                }
            }
            // The text color is a choice of the dark mode (DEC-181).
            if (dark) SwitchRow(stringResource(R.string.set_white_text), whiteText, onWhiteText, Modifier.testTag("appearance-white-text"), description = stringResource(R.string.set_white_text_hint))
        }
    }
}

/** A variant of the feminine theme: its two colors, its name and a check when chosen (DEC-181). */
@Composable
private fun VariantOption(name: String, colors: Pair<String, String>, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, shape)
            .clickable(onClick = onClick).padding(horizontal = Spacing.m, vertical = 12.dp)
            .semantics { this.selected = selected },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
            listOf(colors.first, colors.second).forEach {
                Box(Modifier.size(22.dp).clip(CircleShape).background(hex(it))
                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape))
            }
        }
        Text(name, style = MaterialTheme.typography.bodyLarge, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f))
        if (selected) AppIcon("act_check", null, size = 22.dp, tint = MaterialTheme.colorScheme.primary)
    }
}

/** The feminine theme as it is stored, inside the appearance settings. */
@Composable
fun FeminineThemeSetting(model: OtherSettingsViewModel = viewModel()) {
    val prefs by model.preferences.collectAsState()
    val show = report()
    val p = prefs ?: return
    FeminineThemeCard(
        feminine = p.theme == Theme.FEMININE.code, dark = LocalThemeChoice.current.dark, variant = DarkIconColors.fromCode(p.darkIconColors), whiteText = p.whiteText,
        onFeminine = { model.theme(if (it) Theme.FEMININE else Theme.NEUTRAL, show) }, onVariant = { model.darkVariant(it, show) }, onWhiteText = { model.whiteText(it, show) },
    )
}
