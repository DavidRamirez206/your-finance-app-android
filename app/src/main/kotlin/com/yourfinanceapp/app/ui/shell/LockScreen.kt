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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.settings.PinSheet
import com.yourfinanceapp.app.ui.settings.SignOutDialogs
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.settings.AppLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration

/** What the lock screen offers (FR-SET-006, BR-SET-005, BR-SET-011); [pinLength] is null when it is not known. */
data class LockState(val fingerprint: Boolean, val needsSignIn: Boolean, val pinLength: Int? = AppLock.PIN_LENGTH)

/** The ways in without the PIN (BR-SET-005, BR-SET-011): signing in again, or signing out. */
class LockExits(
    /** False for who signs in with Google only. */
    val hasPassword: Boolean = true,
    val offersFingerprint: Boolean = false,
    /** Signs in again with this password, or with Google when null; when it answers OK the lock is off. */
    val signInAgain: suspend (String?) -> SignInAgain = { SignInAgain.FAILED },
    /** A new PIN, once signed in again. */
    val newPin: (String, String, Boolean) -> RuleResult<Unit> = { _, _, _ -> RuleResult.ok(Unit) },
    val signOut: (Boolean, (SignOutResult) -> Unit) -> Unit = { _, _ -> },
    /** Leaves the lock screen: the lock is off, set again, or the session ended. */
    val onOpen: () -> Unit = {},
)

/**
 * The app lock (FR-SET-006): nothing of the user's data shows until the PIN or the fingerprint is given. A
 * wrong PIN shakes the dots and clears them, and several in a row make the next one wait (BR-SET-012). Who
 * forgot the PIN, or whose PIN the phone lost (BR-SET-011), gets in by signing in again ([exits]).
 */
@Composable
fun LockScreen(state: LockState, onPin: (String) -> Boolean, onFingerprint: () -> Unit, waitLeft: () -> Duration = { Duration.ZERO }, exits: LockExits = LockExits()) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(0) }
    var showWrong by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(waitLeft()) }
    var forgot by rememberSaveable { mutableStateOf(false) }
    // Never kept by Android: brought back over another lock, it would let anyone set a new PIN.
    var renewing by remember { mutableStateOf(false) }
    val length = state.pinLength ?: AppLock.PIN_LONGEST
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val reduce = LocalThemeChoice.current.reduceMotion
    LaunchedEffect(state.fingerprint) { if (state.fingerprint) onFingerprint() }
    LaunchedEffect(wrong) {
        left = waitLeft()
        while (left > Duration.ZERO) {
            delay(minOf(1_000L, left.toMillis()).coerceAtLeast(1L))
            left = waitLeft()
        }
    }
    fun submit() {
        if (pin.length < AppLock.PIN_LENGTH) return
        if (onPin(pin)) return
        wrong++
        showWrong = true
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
                Text(stringResource(R.string.lock_lost_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.size(Spacing.s))
                Text(stringResource(R.string.lock_lost_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.size(Spacing.xl))
                PrimaryButton(stringResource(R.string.lock_sign_in_again), { forgot = true }, Modifier.fillMaxWidth().testTag("lock-sign-in"))
                return@Column
            }
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.size(Spacing.s))
            val waiting = left > Duration.ZERO
            Text(
                when {
                    waiting -> stringResource(R.string.lock_wait, left.plusMillis(999).seconds.let { "%d:%02d".format(it / 60, it % 60) })
                    showWrong -> stringResource(R.string.lock_wrong_pin)
                    else -> " "
                },
                Modifier.testTag("lock-message"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.size(Spacing.l))
            Row(
                Modifier.graphicsLayer { translationX = shake.value.dp.toPx() }.semantics { contentDescription = "${pin.length}" },
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                repeat(length) { i ->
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
                onDigit = { d -> if (pin.length < length) { pin += d; showWrong = false; if (pin.length == length) submit() } },
                onDelete = { pin = pin.dropLast(1) },
                // The last digit opens by itself; only a PIN of unknown length needs to be sent.
                onOk = if (state.pinLength == null) ::submit else null,
                okEnabled = pin.length >= AppLock.PIN_LENGTH && !waiting,
                enabled = !waiting,
            )
            Spacer(Modifier.size(Spacing.m))
            if (state.fingerprint) QuietButton(stringResource(R.string.lock_use_fingerprint), onFingerprint, Modifier.testTag("fingerprint"))
            QuietButton(stringResource(R.string.lock_forgot), { forgot = true }, Modifier.testTag("lock-forgot"))
        }
    }
    if (forgot) ForgotPinSheet(exits, onSignedIn = { forgot = false; renewing = true }, onDismiss = { forgot = false })
    if (renewing) NewPinSheet(exits)
}

/** Signing in again without the PIN: with the password, or with Google for who has none; or signing out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ForgotPinSheet(exits: LockExits, onSignedIn: () -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    val scope = rememberCoroutineScope()
    // A secret stays in memory: it is never part of what Android keeps of the app (NFR-SEC-005).
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf<Int?>(null) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    fun signIn(with: String?) {
        busy = true
        failed = null
        scope.launch {
            val answer = exits.signInAgain(with)
            busy = false
            if (answer == SignInAgain.OK) onSignedIn() else failed = ActionMessages.of(answer)
        }
    }
    FormSheet(onDismiss, holds = listOf(password.length)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("forgot-pin"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.lock_forgot), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.lock_forgot_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (exits.hasPassword) {
                    AppTextField(password, { password = it; failed = null }, stringResource(R.string.set_password), Modifier.testTag("forgot-password"),
                        error = failed?.let { stringResource(it) }, password = true, keyboard = KeyboardType.Password)
                    PrimaryButton(stringResource(R.string.lock_sign_in_again), { signIn(password) }, Modifier.fillMaxWidth().testTag("forgot-confirm"), enabled = password.isNotEmpty() && !busy)
                } else {
                    failed?.let { Text(stringResource(it), Modifier.testTag("forgot-error"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    PrimaryButton(stringResource(R.string.entry_google), { signIn(null) }, Modifier.fillMaxWidth().testTag("forgot-google"), enabled = !busy)
                }
                QuietButton(stringResource(R.string.set_sign_out), { leaving = true }, Modifier.fillMaxWidth().testTag("forgot-sign-out"), enabled = !busy)
                Spacer(Modifier.size(Spacing.l))
            }
            if (leaving) SignOutDialogs(exits.signOut, onDone = { leaving = false; exits.onOpen() }, onDismiss = { leaving = false })
        }
    }
}

/** Signed in again: a new PIN right away, or none by closing it. */
@Composable
private fun NewPinSheet(exits: LockExits) {
    var refused by rememberSaveable { mutableStateOf<Int?>(null) }
    PinSheet(exits.offersFingerprint, error = refused, onSave = { pin, again, fingerprint ->
        when (val saved = exits.newPin(pin, again, fingerprint)) {
            is RuleResult.Ok -> exits.onOpen()
            is RuleResult.Rejected -> refused = UserMessages.refusal(saved.violation.ruleId, saved.violation.detail)
        }
    }, onDismiss = exits.onOpen)
}

@Composable
private fun Keypad(onDigit: (Char) -> Unit, onDelete: () -> Unit, onOk: (() -> Unit)?, okEnabled: Boolean, enabled: Boolean) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) { row.forEach { d -> Key(d.toString(), "key-$d", enabled = enabled) { onDigit(d) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
            Key(icon = "act_back", tag = "key-delete", description = stringResource(R.string.lock_delete_digit), enabled = enabled, onClick = onDelete)
            Key("0", "key-0", enabled = enabled) { onDigit('0') }
            if (onOk != null) Key(icon = "act_check", tag = "key-ok", description = stringResource(R.string.lock_unlock), enabled = okEnabled, onClick = onOk)
            else Spacer(Modifier.size(72.dp))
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
