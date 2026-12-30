package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.PaymentChanges
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardStatement

/**
 * FR-ACC-043, UI-ACC-014: how much the last statement of a credit card asks for, said before paying it. It opens with what the
 * card asks for now and, with another amount, says what the difference is taken for (BR-ACC-046) and how the next payments
 * change. [onSave] takes what the bank charged besides what was calculated, or null for nothing else; its button is the
 * confirmation of the change (SRC L60).
 */
@Composable
fun StatementSheet(view: CardToPay, onSave: (Billed?) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val format = display.format
    val (book, currency) = view.book to view.currency
    val minimum = book.payments.first()
    // Null while it is what the card asks for, which can change while it is seen.
    var amount by rememberSaveable { mutableStateOf<String?>(null) }
    val typed = if (amount == null) minimum.amountMinor else parseMinor(format, amount!!) ?: 0
    val billed = remember(book, typed) { if (typed > 0) CardBilling.readStatement(book, typed) else null }
    val notice = LocalNotice.current
    val keep = keepLanguage()

    FormSheet(onDismiss, holds = listOf(amount)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("statement"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.stm_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                PayBy(minimum, book.today, "statement-pay-by")
                AmountField(amount ?: AmountKeys.plain(minimum.amountMinor, format), { amount = it }, stringResource(R.string.acc_card_minimum), Modifier.fillMaxWidth().testTag("statement-amount"),
                    hint = stringResource(R.string.stm_hint), currency = currency, error = if (typed > 0 && billed == null) stringResource(R.string.msg_c_card_pay_not_interest) else null)
                if (billed != null) {
                    // What it has is not said while it is only what was calculated and nobody said another thing.
                    if (billed != Billed() || book.saidLeft != null) Text(view.billedText(billed) ?: stringResource(R.string.stm_same), Modifier.testTag("statement-difference"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    if (typed != minimum.amountMinor) PaymentChanges(remember(book, billed) { book.changes(book.copy(said = billed)) }, currency)
                }
                PrimaryButton(stringResource(R.string.action_save), {
                    when {
                        typed <= 0 -> notice.show(R.string.msg_c_amount_malformed, true)
                        billed == null -> notice.show(R.string.msg_c_card_pay_not_interest, true)
                        else -> onSave(billed)
                    }
                }, Modifier.fillMaxWidth().testTag("statement-save"), icon = "act_save")
                if (book.saidLeft != null) SecondaryButton(stringResource(R.string.stm_calculated, display.shown(CardStatement.calculatedMinor(book), currency)), { onSave(null) }, Modifier.fillMaxWidth().testTag("statement-calculated"), icon = "act_back")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

/** The [StatementSheet] of the credit card [cardId], at work. */
@Composable
fun StatementRoute(cardId: String, onDone: () -> Unit, model: PayCardViewModel = viewModel()) {
    val notice = LocalNotice.current
    val view by remember(cardId) { model.observe(cardId) }.collectAsState(null)
    var sent by remember { mutableStateOf(false) }
    val shown = view ?: return
    // It was paid on another device.
    if (!CardBilling.asks(shown.book)) return LaunchedEffect(Unit) { onDone() }
    StatementSheet(shown, onDismiss = onDone, onSave = { billed ->
        if (!sent) {
            sent = true
            model.say(cardId, billed, CardStatement.calculatedMinor(shown.book)) { text, error -> sent = false; notice.show(text, error); if (!error) onDone() }
        }
    })
}
