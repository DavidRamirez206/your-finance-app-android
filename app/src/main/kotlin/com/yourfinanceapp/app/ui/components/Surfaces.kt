package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce

/** A rounded card of the theme, with an optional press. */
@Composable
fun AppCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s), content = content)
    }
    if (onClick == null) {
        // A card without an action is plain content, never drawn as disabled.
        Card(modifier, shape = MaterialTheme.shapes.medium, colors = colors, elevation = elevation, content = body)
    } else {
        val interaction = remember { MutableInteractionSource() }
        Card(onClick, modifier.pressBounce(interaction), shape = MaterialTheme.shapes.medium, colors = colors, elevation = elevation, interactionSource = interaction, content = body)
    }
}

/** An icon on a round badge of a color (category, account), with the text rule of DEC-160 for its glyph. */
@Composable
fun IconBadge(key: String, color: Color, onColor: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(44.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        AppIcon(key, null, size = 24.dp, tint = onColor, accent = onColor)
    }
}

/** What cannot be used now looks so, and keeps what it holds in sight. */
private fun Modifier.dimmed(enabled: Boolean): Modifier = if (enabled) this else alpha(0.45f)

/** A row of a list: badge or icon, title, optional subtitle, and what goes at the end (an amount, a switch). */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().dimmed(enabled).clip(MaterialTheme.shapes.medium).let { if (onClick != null) it.clickable(enabled, onClick = onClick) else it }
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        trailing?.invoke(this)
    }
}

/** A chip: rounded, with an optional dot of color when the text must not depend on the color (DEC-160). */
@Composable
fun AppChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, dot: Color? = null, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val container = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val content = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier.dimmed(enabled).pressBounce(interaction).clip(CircleShape).background(container)
            .border(if (selected) 0.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .clickable(interaction, null, enabled, onClick = onClick).semantics { this.selected = selected }.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        dot?.let { Box(Modifier.size(10.dp).clip(CircleShape).background(it)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = content)
    }
}

/** One of the few ways to do something, with what each one means under its name. */
@Composable
fun ChoiceCard(title: String, body: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            RadioButton(selected, onClick = null)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(body, Modifier.testTag("$tag-body"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** What a list shows when it is empty: an icon, a title and what to do next. */
@Composable
fun EmptyState(icon: String, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        AppIcon(icon, null, size = 56.dp, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

/** A title of a section of a screen. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(top = Spacing.xl, bottom = Spacing.s), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

/**
 * A setting that turns on or off: the whole row responds, at least 56 dp tall, with room between the text and
 * the switch and between consecutive rows, so nothing touches.
 */
@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, description: String? = null, icon: String? = null, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth().dimmed(enabled).heightIn(min = 56.dp).clip(MaterialTheme.shapes.medium)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = Spacing.xs, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        icon?.let { AppIcon(it, null, size = 24.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        androidx.compose.material3.Switch(checked, null, enabled = enabled)
    }
}

/**
 * DEC-182: a person or bank created while recording: save it for next times, use it only this time, or go
 * back. Nothing is saved for later without the user saying so.
 */
@Composable
fun SaveContactDialog(title: String, body: String, onSave: () -> Unit, onOnlyOnce: () -> Unit, onCancel: () -> Unit) {
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel, modifier = Modifier.testTag("save-contact"),
        title = { keep { Text(title) } },
        text = { keep { Text(body) } },
        confirmButton = {
            keep {
                // One action per line, full width and apart, so each is easy to tell and to touch.
                Column(Modifier.fillMaxWidth(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(com.yourfinanceapp.app.ui.theme.Spacing.s)) {
                    PrimaryButton(androidx.compose.ui.res.stringResource(com.yourfinanceapp.app.R.string.contact_save), onSave, Modifier.fillMaxWidth().testTag("contact-save"))
                    SecondaryButton(androidx.compose.ui.res.stringResource(com.yourfinanceapp.app.R.string.contact_only_once), onOnlyOnce, Modifier.fillMaxWidth().testTag("contact-once"))
                    QuietButton(androidx.compose.ui.res.stringResource(com.yourfinanceapp.app.R.string.action_cancel), onCancel, Modifier.fillMaxWidth().testTag("contact-cancel"))
                }
            }
        },
    )
}
