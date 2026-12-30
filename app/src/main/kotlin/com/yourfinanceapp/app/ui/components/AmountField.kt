package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.theme.pressBounce
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.money.AmountExpression
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.rules.money.NumberFormat

/** FR-XCT-001: what the calculator keys do to the expression being typed. */
object AmountKeys {
    const val DELETE = "⌫"
    const val CLEAR = "C"
    const val EQUALS = "="
    private const val MAX_LENGTH = 40

    /** Any amount from 0 up to the maximum; each field checks its own bounds when saved. */
    private val ANY = AmountExpression.Bounds(minMinor = 0, maxMinor = Money.MAX_AMOUNT_MINOR)

    fun evaluate(text: String, format: NumberFormat): RuleResult<Long> = AmountExpression.evaluate(text, format, ANY)

    /** The text without thousands separators, as amount fields keep it. */
    fun plain(minor: Long, format: NumberFormat, currency: String? = null): String =
        (if (currency == null) format.format(minor) else format.amount(minor, currency)).replace(format.thousands.toString(), "")

    fun press(text: String, key: String, format: NumberFormat): String = when (key) {
        DELETE -> text.dropLast(1)
        CLEAR -> ""
        EQUALS -> (evaluate(text, format) as? RuleResult.Ok)?.let { plain(it.value, format) } ?: text
        else -> type(text, key, format)
    }

    private const val OPERATORS = "+−×÷"
    private const val INTEGER_DIGITS = 9

    /**
     * BR-XCT-001: a key that would make the entry invalid is not taken. Each number has at most nine integer
     * digits (999,999,999), one decimal separator and two decimals, and no leading zero; a second operator in
     * a row replaces the first; ")" closes only an open "(".
     */
    fun type(text: String, key: String, format: NumberFormat): String {
        if (text.length >= MAX_LENGTH || key.length != 1) return text
        val c = key[0]
        val last = text.lastOrNull()
        val number = text.takeLastWhile { it.isDigit() || it == format.decimal }
        return when {
            c.isDigit() -> {
                val decimals = number.substringAfter(format.decimal, "")
                when {
                    last == ')' -> text
                    format.decimal in number && decimals.length >= 2 -> text
                    format.decimal !in number && number.length >= INTEGER_DIGITS -> text
                    number == "0" -> text.dropLast(1) + c
                    else -> text + c
                }
            }
            c == format.decimal -> when {
                format.decimal in number || last == ')' -> text
                number.isEmpty() -> text + "0" + c
                else -> text + c
            }
            c in OPERATORS -> when {
                last == null -> if (c == '−') text + c else text
                last in OPERATORS -> if (text.length == 1) text else text.dropLast(1) + c
                last == '(' -> if (c == '−') text + c else text
                last == format.decimal -> text
                else -> text + c
            }
            c == '(' -> if (last == null || last in OPERATORS || last == '(') text + c else text
            c == ')' -> if (text.count { it == '(' } > text.count { it == ')' } && (last?.isDigit() == true || last == ')')) text + c else text
            else -> text
        }
    }

    /** A typed text is kept only if every character could have been typed on the keys (for amount text fields). */
    fun accepts(text: String, format: NumberFormat): Boolean = text.fold("") { acc, ch -> type(acc, ch.toString(), format) } == text
}

/**
 * FR-XCT-001: an amount typed on the calculator keys, in every place an amount is entered. The field shows
 * the amount with its thousands separators (BR-XCT-002); tapping it opens the keys, with the result of the
 * expression while it is typed, "Cancel" and "Save". Saving keeps the result, never the expression. [currency] shows
 * beside the amount, and [onCurrency] lets the user choose it (DEC-227).
 */
@Composable
fun AmountField(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, hint: String? = null, enabled: Boolean = true, error: String? = null,
    currency: String? = null, onCurrency: ((String) -> Unit)? = null, currencyTag: String = "amount-currency",
) {
    val format = LocalDisplay.current.format
    var open by rememberSaveable { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                .background(if (enabled) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .clickable(interaction, indication = androidx.compose.material3.ripple(), enabled = enabled, role = Role.Button) { open = true }
                .padding(horizontal = Spacing.l, vertical = Spacing.m),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(AmountGrouping.group(value, format).ifEmpty { "0" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    color = if (value.isEmpty() || !enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
            if (currency != null) CurrencyPill(currency, onCurrency.takeIf { enabled }, currencyTag)
        }
        // What is wrong shows at once, under the field (BR-ACC-004, BR-XCT-001).
        if (error != null) Text(error, Modifier.padding(start = Spacing.l, top = Spacing.xs).testTag("amount-error"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        else if (hint != null) Text(hint, Modifier.padding(start = Spacing.l, top = Spacing.xs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) AmountKeypadSheet(value, label, format, onSave = { open = false; onChange(it) }, onDismiss = { open = false }, currency = currency)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmountKeypadSheet(initial: String, label: String, format: NumberFormat, onSave: (String) -> Unit, onDismiss: () -> Unit, currency: String? = null) {
    val keep = keepLanguage()
    var text by rememberSaveable { mutableStateOf(initial) }
    val result = AmountKeys.evaluate(text, format)
    val hasOperator = text.any { it in "+−×÷()" }
    FormSheet(onDismiss, dirty = text != initial) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().testTag("amount-keypad"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Text(AmountGrouping.group(text, format).ifEmpty { "0" }, Modifier.fillMaxWidth().testTag("amount-keypad-text"), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
                if (hasOperator && result is RuleResult.Ok) {
                    Text("= ${currency?.let { format.amount(result.value, it) } ?: format.format(result.value)}", Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
                }
                // What is wrong is said while typing, never only when saving.
                if (text.isNotEmpty() && result is RuleResult.Rejected && (result.violation.detail == "result above the maximum" || !hasOperator || text.last().isDigit() || text.last() == ')')) {
                    Text(stringResource(amountProblem(result.violation.detail)), Modifier.fillMaxWidth().testTag("amount-keypad-error"), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
                }
                val rows = listOf(
                    listOf(AmountKeys.CLEAR, "(", ")", "÷"),
                    listOf("7", "8", "9", "×"),
                    listOf("4", "5", "6", "−"),
                    listOf("1", "2", "3", "+"),
                    listOf(format.decimal.toString(), "0", AmountKeys.DELETE, AmountKeys.EQUALS),
                )
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        row.forEach { key -> CalcKey(key, Modifier.weight(1f)) { text = AmountKeys.press(text, key, format) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    SecondaryButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f).testTag("amount-cancel"))
                    PrimaryButton(stringResource(R.string.action_save), {
                        // An empty entry clears the field; an unfinished expression stays open.
                        if (text.isEmpty()) onSave("") else (result as? RuleResult.Ok)?.let { onSave(AmountKeys.plain(it.value, format, currency)) }
                    }, Modifier.weight(1f).testTag("amount-save"), enabled = text.isEmpty() || result is RuleResult.Ok)
                }
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

/** The text of what is wrong with an expression (BR-XCT-001). */
fun amountProblem(detail: String?): Int = when {
    detail == "result above the maximum" -> R.string.amount_too_big
    detail == "division by zero" -> R.string.amount_division_by_zero
    detail == "negative result" -> R.string.amount_negative
    else -> R.string.amount_malformed
}

@Composable
private fun CalcKey(key: String, modifier: Modifier, onClick: () -> Unit) {
    val operator = key !in setOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9", ",", ".")
    val interaction = remember { MutableInteractionSource() }
    val description = when (key) { AmountKeys.DELETE -> stringResource(R.string.trx_delete_digit); else -> key }
    Box(
        modifier.height(52.dp).clip(MaterialTheme.shapes.medium)
            .background(if (operator) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface).pressBounce(interaction)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }.testTag("calc-$key"),
        contentAlignment = Alignment.Center,
    ) {
        Text(key, style = MaterialTheme.typography.titleLarge, color = if (operator) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface)
    }
}
