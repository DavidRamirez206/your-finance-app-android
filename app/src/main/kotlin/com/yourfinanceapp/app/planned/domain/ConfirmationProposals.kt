package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.rules.currency.Conversion
import java.time.LocalDate
import java.time.ZoneId

/**
 * Amounts proposed to confirm an occurrence. In another currency they are converted with the stored rate
 * of the day (BR-PLN-010, FR-CUR-005), so they can be proposed without a connection; [rateDate] is the
 * day of that rate, earlier than today while the device has not refreshed its rates (FR-CUR-004 A1).
 */
data class ConfirmationProposal(
    val sameCurrency: Boolean,
    /** Amount of a planned payment, or principal + interest of an installment, in the account's currency. */
    val amountMinor: Long,
    val principalMinor: Long? = null,
    val interestMinor: Long? = null,
    val rateDate: LocalDate? = null,
)

class ConfirmationProposals(private val db: AppDatabase, private val clock: ServerClock, private val rates: DeviceRates) {
    /**
     * Null when the occurrence is not pending, the account is unknown, or the device has no rate for one
     * of the currencies; then the amounts are typed in. An installment is proposed for [payingAccountId].
     */
    suspend fun propose(occurrenceId: String, payingAccountId: String? = null): ConfirmationProposal? = guardedSuspend("planned.propose", null) {
        val occurrence = db.plans().occurrence(occurrenceId)?.takeIf { it.state == "pending" } ?: return@guardedSuspend null
        val payment = db.plans().payment(occurrence.plannedPaymentId) ?: return@guardedSuspend null
        val installment = payment.installmentPlanId != null
        val account = db.ledger().account((if (installment) payingAccountId else payment.accountId) ?: return@guardedSuspend null) ?: return@guardedSuspend null
        val principal = occurrence.principalMinor
        val interest = occurrence.interestMinor ?: 0
        if (account.currency == payment.currency) {
            return@guardedSuspend if (installment && principal != null) {
                ConfirmationProposal(true, principal + interest, principal, interest)
            } else {
                ConfirmationProposal(true, payment.amountMinor)
            }
        }
        val time = clock.now()
        val today = time.instant.atZone(ZoneId.of(time.zone)).toLocalDate()
        val rate = rates.rate(payment.currency, account.currency, today) ?: return@guardedSuspend null
        fun convert(minor: Long) = Conversion.convert(minor, rate.rate)
        return@guardedSuspend if (installment && principal != null) {
            val paidPrincipal = convert(principal)
            val paidInterest = convert(interest)
            ConfirmationProposal(false, paidPrincipal + paidInterest, paidPrincipal, paidInterest, rate.rateDate)
        } else {
            ConfirmationProposal(false, convert(payment.amountMinor), rateDate = rate.rateDate)
        }
    }
}
