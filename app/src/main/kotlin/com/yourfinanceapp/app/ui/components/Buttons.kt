package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.ui.theme.pressBounce

/** The main action of a screen: a pill that bounces when pressed and taps the vibration motor. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current
    val sound = com.yourfinanceapp.app.ui.feedback.LocalSound.current
    Button(
        onClick = { view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); sound(com.yourfinanceapp.app.ui.feedback.SoundEvent.TAP); onClick() },
        modifier = modifier.heightIn(min = 52.dp).pressBounce(interaction), enabled = enabled, interactionSource = interaction,
        shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
    ) { ButtonContent(text, icon, MaterialTheme.colorScheme.onPrimary) }
}

/** A secondary action: outlined pill. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val sound = com.yourfinanceapp.app.ui.feedback.LocalSound.current
    OutlinedButton(
        onClick = { sound(com.yourfinanceapp.app.ui.feedback.SoundEvent.TAP); onClick() }, modifier = modifier.heightIn(min = 52.dp).pressBounce(interaction), enabled = enabled, interactionSource = interaction,
        shape = MaterialTheme.shapes.large, border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
    ) { ButtonContent(text, icon, MaterialTheme.colorScheme.primary) }
}

/** A quiet action, such as "Cancel". */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    TextButton(onClick = onClick, modifier = modifier.pressBounce(interaction), interactionSource = interaction, shape = MaterialTheme.shapes.large) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** The floating action, such as "Add a transaction". */
@Composable
fun AddButton(contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    FloatingActionButton(
        onClick = onClick, modifier = modifier.pressBounce(interaction), interactionSource = interaction, shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
    ) { AppIcon("act_add", contentDescription, size = 28.dp, tint = MaterialTheme.colorScheme.onPrimary) }
}

@Composable
private fun ButtonContent(text: String, icon: String?, color: androidx.compose.ui.graphics.Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { AppIcon(it, null, size = 20.dp, tint = color) }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
