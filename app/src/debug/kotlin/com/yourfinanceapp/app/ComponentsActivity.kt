package com.yourfinanceapp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.components.AddButton
import com.yourfinanceapp.app.ui.components.AmountText
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ColorPicker
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.EvenGrid
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.ListRow
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SectionTitle
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.Ink
import com.yourfinanceapp.app.ui.theme.LocalAppColors
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Palettes
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.hex
import com.yourfinanceapp.app.ui.theme.systemReducesMotion
import com.yourfinanceapp.rules.icon.IconCatalog

/** Debug builds only (phase 6): every component of the design system, to review before building screens. */
class ComponentsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ComponentsPage() }
    }
}

@Composable
fun ComponentsPage() {
    var feminine by remember { mutableStateOf(false) }
    var dark by remember { mutableStateOf(false) }
    var whiteText by remember { mutableStateOf(false) }
    var iconPair by remember { mutableStateOf(0) }
    val reduce = systemReducesMotion()
    AppTheme(ThemeChoice(feminine, dark, whiteText, reduce, iconPair)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.l, vertical = Spacing.m),
            ) {
                Text("Design system", Modifier.padding(top = Spacing.m, bottom = Spacing.l), style = MaterialTheme.typography.headlineLarge)
                Toggle("Feminine theme", feminine) { feminine = it }
                Toggle("Dark mode", dark) { dark = it }
                if (feminine) Toggle("White text", whiteText) { whiteText = it }
                if (feminine && dark) IconPairs(iconPair) { iconPair = it }
                Palette()
                Typography()
                Controls()
                Icons()
            }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) =
    SwitchRow(label, value, onChange, Modifier.testTag("toggle-$label"))

/** The palette of the theme with the text the rule gives, and the contrast report (a report, not a filter). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Palette() {
    val theme = LocalThemeChoice.current
    SectionTitle("Palette and contrast report")
    Text("Each color with its text. Below 4.5:1 the color goes to an icon, border, bar or dot, or to large bold text.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.size(Spacing.m))
    Palettes.of(theme.feminine).forEach { color ->
        val ratio = Ink.report(color.hex, theme.feminine, theme.whiteText)
        val passes = ratio >= Ink.MIN_CONTRAST
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs).testTag("swatch-${color.key}"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(150.dp).clip(MaterialTheme.shapes.small).background(hex(color.hex)).padding(10.dp)) {
                Text(color.key, style = MaterialTheme.typography.labelLarge.merge(inkOn(color.hex)), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(Spacing.m))
            Text("%.1f:1".format(ratio), Modifier.width(60.dp), style = MaterialTheme.typography.labelMedium)
            if (passes) {
                Text("text on color", style = MaterialTheme.typography.bodySmall)
            } else {
                Box(Modifier.size(12.dp).clip(MaterialTheme.shapes.extraSmall).background(hex(color.hex)))
                Spacer(Modifier.width(6.dp))
                Text("dot + theme text", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Typography() {
    SectionTitle("Typography: Plus Jakarta Sans")
    val t = MaterialTheme.typography
    listOf("Display" to t.displaySmall, "Headline" to t.headlineMedium, "Title" to t.titleLarge, "Body" to t.bodyLarge, "Label" to t.labelLarge).forEach { (name, style) ->
        Text("$name · Your finances, in order", Modifier.padding(vertical = Spacing.xs), style = style)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls() {
    var hidden by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf(1_250_000) }
    var text by remember { mutableStateOf("") }
    var chip by remember { mutableStateOf(0) }
    var dialog by remember { mutableStateOf(false) }
    var color by remember { mutableStateOf("#00943e") }
    val app = LocalAppColors.current
    SectionTitle("Buttons")
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        PrimaryButton("Save", { amount += 50_000 }, icon = "act_save")
        SecondaryButton("Delete", { dialog = true }, icon = "act_delete")
    }
    Spacer(Modifier.size(Spacing.m))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
        QuietButton("Cancel", {})
        AddButton("Add a transaction", { amount += 10_000 })
    }
    SectionTitle("Amount")
    AmountText("$ %,d".format(amount), hidden, Modifier.padding(bottom = Spacing.s))
    Toggle("Hide amounts", hidden) { hidden = it }
    SectionTitle("Chips")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        listOf("This month", "Last 30 days", "This year").forEachIndexed { i, label -> AppChip(label, chip == i, { chip = i }) }
        AppChip("Food", false, {}, dot = hex(color))
    }
    SectionTitle("Cards and rows")
    AppCard(Modifier.fillMaxWidth(), onClick = {}) {
        ListRow("Groceries", subtitle = "Food · Today", leading = { IconBadge("cat_food_groceries", app.expense, Color.White) }, trailing = { Text("- $ 85,000", color = app.expense, fontWeight = FontWeight.Bold) })
        ListRow("Salary", subtitle = "Income · Yesterday", leading = { IconBadge("cat_income_salary", app.income, Color.White) }, trailing = { Text("+ $ 4,000,000", color = app.income, fontWeight = FontWeight.Bold) })
        ListRow("To savings", subtitle = "Transfer", leading = { IconBadge("trx_transfer", app.transfer, Color.White) })
    }
    SectionTitle("Field")
    AppTextField(text, { text = it }, "Note", icon = "act_note", error = if (text.length > 30) "At most 30 characters" else null)
    SectionTitle("Confirmation")
    SecondaryButton("Show confirmation", { dialog = true })
    if (dialog) ConfirmDialog("Delete this transaction?", "Its effect on the account is reverted.", "Delete", "Keep", { dialog = false }, { dialog = false }, destructive = true)
    SectionTitle("Color picker")
    ColorPicker(color, { color = it }, "Savings account")
    SectionTitle("Empty state")
    EmptyState("nav_goals", "No goals yet", "Create one and watch it grow.", action = { PrimaryButton("New goal", {}) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Icons() {
    val feminine = LocalThemeChoice.current.feminine
    SectionTitle(if (feminine) "Icons: feminine, all keys" else "Icons: neutral, all keys")
    val keys = IconCatalog.allKeys
    EvenGrid(keys, cell = 52.dp) { key ->
        Box(Modifier.size(52.dp).clip(MaterialTheme.shapes.small).border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
            AppIcon(key, key, size = 32.dp)
        }
    }
    Spacer(Modifier.size(Spacing.xxl))
}

/** Under review: the pair of colors of the feminine icons in dark mode. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconPairs(selected: Int, onSelect: (Int) -> Unit) {
    Text("Icon colors in dark mode", Modifier.padding(top = Spacing.m), style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s), modifier = Modifier.padding(vertical = Spacing.s)) {
        listOf("A · Rose + Honey", "B · Lilac + Coral", "C · Orchid + Lavender").forEachIndexed { i, label ->
            AppChip(label, selected == i, { onSelect(i) }, Modifier.testTag("pair-$i"))
        }
    }
}
