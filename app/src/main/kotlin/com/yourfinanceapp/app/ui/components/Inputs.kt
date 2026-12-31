package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.yourfinanceapp.app.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.yourfinanceapp.app.ui.theme.AmountStyle
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice

/**
 * A text field of the theme: rounded, with its label, an error in words, and an optional leading icon. A
 * [password] field hides what is typed and offers to show it; [keyboard] picks the keyboard.
 */
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    icon: String? = null,
    singleLine: Boolean = true,
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    hint: String? = null,
    /** An amount: shown with the thousands separator of this format while typed (BR-XCT-002). */
    amount: com.yourfinanceapp.rules.money.NumberFormat? = null,
    enabled: Boolean = true,
    /** A fixed text after what is typed, such as "%" (DEC-173). */
    suffix: String? = null,
    /** What the field accepts and how it is checked while typed; null keeps what the caller filters. */
    text: TextSpec? = null,
) {
    var shown by rememberSaveable { mutableStateOf(false) }
    // The message waits for the first change, so an empty form does not open full of errors.
    var touched by rememberSaveable { mutableStateOf(false) }
    val own = text?.takeIf { touched }?.problem(value)?.let { (res, arg) -> if (arg != null) stringResource(res, arg) else stringResource(res) }
    val counter = text?.takeIf { !it.digits && it.max >= 50 }?.let { spec ->
        val used = value.codePointCount(0, value.length)
        if (used >= spec.max * 4 / 5) "$used/${spec.max}" else null
    }
    val shownError = error ?: own
    OutlinedTextField(
        value = value, onValueChange = { typed ->
            touched = true
            val kept = text?.accept(typed) ?: typed
            if (amount == null) onValueChange(kept)
            else AmountGrouping.clean(kept, amount).let { clean -> if (AmountKeys.accepts(clean, amount)) onValueChange(clean) }
        }, modifier = modifier.fillMaxWidth(), label = { Text(label) },
        enabled = enabled,
        suffix = suffix?.let { { Text(it) } },
        singleLine = singleLine, isError = shownError != null, shape = MaterialTheme.shapes.small,
        supportingText = (shownError ?: hint ?: counter)?.let { message ->
            {
                androidx.compose.foundation.layout.Row {
                    Text(message, Modifier.weight(1f).testTag("field-message"))
                    if (counter != null && message != counter) Text(counter)
                }
            }
        },
        leadingIcon = icon?.let { { AppIcon(it, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) } },
        trailingIcon = if (!password) null else {
            {
                IconButton({ shown = !shown }, Modifier.testTag("show-password")) {
                    AppIcon(if (shown) "act_hide" else "act_show", stringResource(if (shown) R.string.field_hide_password else R.string.field_show_password), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        visualTransformation = when {
            password && !shown -> PasswordVisualTransformation()
            amount != null -> AmountGrouping.transformation(amount)
            else -> VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboard,
            autoCorrectEnabled = !password && keyboard == KeyboardType.Text,
            capitalization = if (keyboard == KeyboardType.Text && !password) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
        ),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outline),
    )
}

/**
 * An amount that rolls to its new value (ADR-0033) and rises into its place when it comes in with its screen (DEC-322), masked
 * while "hide amounts" is on (BR-SET-002). [text] is already formatted with the user's number format.
 */
@Composable
fun AmountText(text: String, hidden: Boolean, modifier: Modifier = Modifier, style: TextStyle = AmountStyle, color: Color = MaterialTheme.colorScheme.onSurface) {
    val reduce = LocalThemeChoice.current.reduceMotion
    AnimatedContent(
        targetState = if (hidden) HIDDEN else text, modifier = modifier.rising(), label = "amount",
        transitionSpec = {
            if (reduce) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
            else (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut())
        },
    ) { shown -> Text(shown, style = style, color = color) }
}

const val HIDDEN_AMOUNT = "••••••"
private const val HIDDEN = HIDDEN_AMOUNT

/**
 * Every change asks to confirm (SRC L60, L114): the question, what happens, and the two answers. [onClose] is the
 * phone's back or a touch outside: the same as [onDismiss], unless that answer does something of its own.
 */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, dismiss: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = false, onClose: () -> Unit = onDismiss) {
    // The dialog opens in a window of its own: its texts keep the app's language.
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    AlertDialog(
        onDismissRequest = onClose, shape = MaterialTheme.shapes.large,
        title = { keep { Text(title, style = MaterialTheme.typography.titleLarge) } },
        text = { keep { Text(body, style = MaterialTheme.typography.bodyMedium) } },
        confirmButton = {
            keep { if (destructive) SecondaryButton(confirm, onConfirm, Modifier.testTag("confirm-yes")) else PrimaryButton(confirm, onConfirm, Modifier.testTag("confirm-yes")) }
        },
        dismissButton = { keep { QuietButton(dismiss, onDismiss, Modifier.testTag("confirm-no")) } },
    )
}
