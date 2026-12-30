package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.PaymentChange
import com.yourfinanceapp.rules.interest.Installment
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PlanTerms
import java.time.LocalDate
import kotlin.math.abs

/** BR-ACC-013: what is paid each month; when it is not always the same, the first ones and the last one apart (BR-ACC-037, BR-ACC-042, BR-ACC-043). */
@Composable
internal fun PlanLines(plan: List<Installment>, terms: PlanTerms?, currency: String) {
    val display = LocalDisplay.current
    @Composable
    fun line(label: Int, tag: String, installment: Installment, date: LocalDate = installment.dueDate) =
        PlanLine(stringResource(label, longDate(date.toString())), display.shown(installment.amountMinor, currency), "installments-$tag")
    val interest = display.shown(plan.sumOf { it.interestMinor }, currency)
    if (terms == null || plan.size == 1) {
        line(R.string.trx_installments_only, "only", plan.first())
        PlanLine(stringResource(R.string.trx_installments_interest), interest, "installments-interest")
        return
    }
    val goesDown = terms.method == PlanMethod.CONSTANT_PRINCIPAL
    val hasInterest = terms.monthlyRate.signum() > 0
    // The interest of the first one then comes with the second one.
    val firstWithout = hasInterest && plan.first().interestMinor == 0L
    // What most of them are, but for a few cents: the last one takes what is left, and the first ones can have more or less.
    val usual = plan[if (goesDown) 1 else maxOf(plan.size / 2, minOf(2, plan.lastIndex))].amountMinor
    fun differs(installment: Installment) = abs(installment.amountMinor - usual) > plan.size
    val firstLower = plan.first().amountMinor < usual && differs(plan.first())
    val apart = if (goesDown) (if (firstLower) 2 else 1) else plan.takeWhile(::differs).size
    line(if (apart == 0) R.string.trx_installments_each else R.string.trx_installments_first, "first", plan.first())
    if (apart > 1 && plan.size > 2) line(R.string.trx_installments_second, "second", plan[1])
    val rest = if (apart > 0 && !goesDown) plan.drop(apart) else emptyList()
    if (rest.size > 1 && !differs(rest.last())) line(R.string.trx_installments_rest, "last", rest.first(), rest.last().dueDate)
    else {
        if (rest.size > 1) line(R.string.trx_installments_rest, "rest", rest.first(), rest[rest.lastIndex - 1].dueDate)
        line(R.string.trx_installments_last, "last", plan.last())
    }
    PlanLine(stringResource(R.string.trx_installments_interest), interest, "installments-interest")
    when {
        firstWithout -> R.string.trx_installments_why_first
        firstLower -> R.string.trx_installments_why_later
        !hasInterest -> null
        goesDown -> R.string.trx_installments_why
        apart > 0 -> R.string.trx_installments_why_waiting
        else -> R.string.trx_installments_why_same
    }?.let { Explanation(it, "installments-why") }
}

@Composable
private fun PlanLine(label: String, amount: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
}

/** What a field or a figure means, in small letters. */
@Composable
internal fun Explanation(text: Int, tag: String) = Text(stringResource(text), Modifier.testTag(tag), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** How much more interest there is with a change or, below 0, how much is saved; nothing when it is the same. */
@Composable
internal fun ExtraInterest(extraMinor: Long, currency: String, tag: String) {
    if (extraMinor != 0L) Text(
        stringResource(if (extraMinor > 0) R.string.chg_more_interest else R.string.chg_less_interest, LocalDisplay.current.shown(abs(extraMinor), currency)),
        Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
    )
}

/** How the next payments of a card that owes [book] change when it owes [after] or, when nothing is left to pay, that. */
@Composable
internal fun CardAfter(book: CardBook, after: CardBook, currency: String) {
    PaymentChanges(remember(book, after) { book.changes(after) }, currency)
    if (after.payments.isEmpty()) Text(
        if (after.balanceMinor > 0) stringResource(R.string.pay_in_favor, LocalDisplay.current.shown(after.balanceMinor, currency)) else stringResource(R.string.pay_nothing_left),
        Modifier.testTag("pay-nothing-left"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
    )
}

/** FR-ACC-037: what the next payment of the card will be with a change, and the one after it, against what they are now. */
@Composable
internal fun PaymentChanges(changes: List<PaymentChange>, currency: String) {
    val (first, next) = changes.ifEmpty { return }
    val display = LocalDisplay.current
    @Composable
    fun said(who: String, change: PaymentChange, back: Boolean = false, same: Boolean = false): String {
        val after = display.shown(change.afterMinor, currency)
        return when {
            back -> stringResource(R.string.trx_payment_back, who, after)
            change.beforeMinor == change.afterMinor -> stringResource(R.string.trx_payment_stays, who, after)
            change.beforeMinor == 0L || same -> stringResource(R.string.trx_payment_will_be, who, after)
            else -> stringResource(R.string.trx_payment_goes, who, display.shown(change.beforeMinor, currency), after)
        }
    }
    val who = first.date?.let { stringResource(R.string.trx_payment_of, longDate(it.toString())) } ?: stringResource(R.string.trx_payment_next)
    Text(said(who, first), Modifier.testTag("payment-first"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    if (next.afterMinor > 0) Text(
        said(stringResource(R.string.trx_payment_after), next, back = first.beforeMinor != first.afterMinor && next.afterMinor == first.beforeMinor, same = next.afterMinor == first.afterMinor),
        Modifier.testTag("payment-after"), style = MaterialTheme.typography.bodyMedium,
    )
}
