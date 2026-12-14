package com.yourfinanceapp.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import kotlinx.coroutines.launch

/** What the lock screen offers (FR-SET-006, BR-SET-005, BR-SET-011). */
data class LockState(val fingerprint: Boolean, val needsSignIn: Boolean)

/** The longest PIN (BR-SET-005: 4 to 6 digits). */
const val PIN_MAX = 6
private const val PIN_MIN = 4

/**
 * The app lock (FR-SET-006): nothing of the user's data shows until the PIN or the fingerprint is given. A
 * wrong PIN shakes the dots and clears them. With an unreadable PIN (BR-SET-011) only signing in again opens it.
 */
@Composable
fun LockScreen(state: LockState, onPin: (String) -> Boolean, onFingerprint: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val reduce = LocalThemeChoice.current.reduceMotion
    LaunchedEffect(state.fingerprint) { if (state.fingerprint) onFingerprint() }
    fun submit() {
        if (pin.length < PIN_MIN) return
        if (onPin(pin)) return
        wrong = true
        pin = ""
        if (!reduce) scope.launch {
            shake.animateTo(0f, keyframes { durationMillis = 360; -18f at 60; 16f at 120; -10f at 200; 6f at 270; 0f at 360 })
        }
    }
    Surface(Modifier.fillMaxSize().testTag("lock"), color = MaterialTheme.colorScheme.background) {
        Column(
            // Scrolls on small phones, so the keypad is never cut off.
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            AppIcon("act_lock", null, size = 56.dp, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(Spacing.l))
            if (state.needsSignIn) {
                Text(stringResource(R.string.lock_needs_sign_in), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                return@Column
            }
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.size(Spacing.s))
            Text(
                if (wrong) stringResource(R.string.lock_wrong_pin) else " ",
                Modifier.testTag("lock-message"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.size(Spacing.l))
            Row(
                Modifier.graphicsLayer { translationX = shake.value.dp.toPx() }.semantics { contentDescription = "${pin.length}" },
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                repeat(PIN_MAX) { i ->
                    val filled = i < pin.length
                    Box(
                        Modifier.size(16.dp).clip(CircleShape)
                            .background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
            }
            Spacer(Modifier.size(Spacing.xl))
            Keypad(
                onDigit = { d -> if (pin.length < PIN_MAX) { pin += d; wrong = false; if (pin.length == PIN_MAX) submit() } },
                onDelete = { pin = pin.dropLast(1) },
                onOk = ::submit,
                okEnabled = pin.length >= PIN_MIN,
            )
            if (state.fingerprint) {
                Spacer(Modifier.size(Spacing.m))
                QuietButton(stringResource(R.string.lock_use_fingerprint), onFingerprint, Modifier.testTag("fingerprint"))
            }
        }
    }
}

@Composable
private fun Keypad(onDigit: (Char) -> Unit, onDelete: () -> Unit, onOk: () -> Unit, okEnabled: Boolean) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) { row.forEach { d -> Key(d.toString(), "key-$d") { onDigit(d) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
            Key(icon = "act_back", tag = "key-delete", description = stringResource(R.string.lock_delete_digit), onClick = onDelete)
            Key("0", "key-0") { onDigit('0') }
            Key(icon = "act_check", tag = "key-ok", description = stringResource(R.string.lock_unlock), enabled = okEnabled, onClick = onOk)
        }
    }
}

@Composable
private fun Key(
    text: String? = null,
    tag: String,
    icon: String? = null,
    description: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(72.dp).pressBounce(interaction).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(interaction, null, enabled = enabled, onClick = onClick).testTag(tag)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f },
        contentAlignment = Alignment.Center,
    ) {
        if (text != null) Text(text, style = MaterialTheme.typography.headlineSmall)
        if (icon != null) AppIcon(icon, description, size = 28.dp)
    }
}
