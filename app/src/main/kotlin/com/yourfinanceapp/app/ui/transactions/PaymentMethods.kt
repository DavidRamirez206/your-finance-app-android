package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.accounts.DebitCardMaker
import com.yourfinanceapp.app.ui.accounts.DebitCardSheet
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions

/**
 * BR-TRX-005, BR-TRX-028: how a record of [type] can be paid from this account. One being edited can go on with the
 * method it has, [kept], while it stays in its account, although the account no longer offers it.
 */
fun AccountOption?.methods(type: TransactionType, kept: PaymentMethod? = null): List<PaymentMethod> {
    val offered = Transactions.paymentMethods(type, this?.type, debitCard = this?.debitCards.orEmpty().isNotEmpty() || kept == PaymentMethod.DEBIT_CARD)
    return if (kept == null || kept in offered || offered.size == 1 || !kept.allowedFor(type)) offered else offered + kept
}

/**
 * DEC-178, DEC-230, DEC-235: how a record is paid. It follows the account: the only method it offers or the one
 * suggested for it, until the user picks another one that the account offers.
 */
class MethodChoice {
    var method by mutableStateOf<PaymentMethod?>(null)

    /** What the account set or suggested, which is not a choice of the user. */
    private var proposed by mutableStateOf<PaymentMethod?>(null)

    fun follow(offered: List<PaymentMethod>, suggested: PaymentMethod?) {
        val own = method?.takeIf { it != proposed && it in offered }
        proposed = offered.singleOrNull() ?: suggested
        method = if (offered.size > 1 && own != null) own else proposed
    }
}

/**
 * BR-TRX-003, DEC-178, DEC-235: how it is paid, beside its [account]: the methods [offered], and the debit card of the
 * account, which is registered right here when it is missing.
 */
@Composable
fun MethodField(type: TransactionType, account: AccountOption?, offered: List<PaymentMethod>, choice: MethodChoice, cards: DebitCardMaker, tag: String) {
    var adding by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.trx_method), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            offered.forEach { m ->
                AppChip(stringResource(methodLabel(m)), m == choice.method, { if (offered.size > 1) choice.method = m.takeIf { it != choice.method } }, Modifier.testTag("$tag-${m.code}"))
            }
            if (account != null && account.takesDebitCard && Transactions.paysWithDebitCard(type, account.type) && PaymentMethod.DEBIT_CARD !in offered) {
                AppChip("+ ${stringResource(R.string.method_debit_card)}", false, { adding = true }, Modifier.testTag("$tag-new-debit-card"))
            }
        }
        if (offered.size == 1) {
            Text(stringResource(R.string.trx_method_by_account), Modifier.testTag("$tag-by-account"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (adding && account != null) {
        DebitCardSheet(listOf(account), cards, onSaved = { adding = false; choice.method = PaymentMethod.DEBIT_CARD }, onDismiss = { adding = false })
    }
}
