package com.yourfinanceapp.app.accounts.domain

import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.planned.domain.PendingInstallments
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardStatement
import com.yourfinanceapp.rules.account.LoweredPlan
import com.yourfinanceapp.rules.card.FeeCharge
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

/** What a credit card owes, read from the device as the rules take it (BR-ACC-038, BR-ACC-039). */
class CardBooks(private val db: AppDatabase) {
    /** What [accountId] owes on [today]; null when it is not a credit card. The id of each charge is that of its planned payment. */
    suspend fun of(accountId: String, today: LocalDate, zone: ZoneId): CardBook? = db.ledger().account(accountId)?.let { of(it, today, zone) }

    /** What [card] owes on the days it says, which may not be saved yet. */
    suspend fun of(card: AccountEntity, today: LocalDate, zone: ZoneId): CardBook? {
        if (card.type != AccountType.CREDIT_CARD.code) return null
        val accountId = card.id
        val recordedIn = db.ledger().inInstallmentsOf(accountId).associate { PlanIds.payment(PlanIds.forTransaction(it.id)) to it.installments }
        val movements = db.ledger().loweredPlans()
        val lowered = movements.flatMap { t ->
            PrepaidPlan.lowered(t.prepaidPlan).map { it.paymentId to LoweredPlan(it.installments, ahead = t.origin == TransactionOrigin.INSTALLMENT.code) }
        }.groupBy({ it.first }, { it.second })
        val terms = db.plans().paymentsOfAccount(accountId).associate { it.id to it.terms }
        val charges = db.plans().installmentsOf(accountId).groupBy { it.plannedPaymentId }.mapNotNull { (id, rows) ->
            fun those(state: String) = rows.filter { it.state == state }.mapIndexed(PendingInstallments::installment)
            val pending = those("pending").ifEmpty { return@mapNotNull null }
            val paid = those("confirmed")
            val before = lowered[id].orEmpty()
            // Any other part of its debt (BR-ACC-041) was in as many as it had before a payment ahead left it in fewer.
            CardCharge(id, recordedIn[id] ?: (paid.size + maxOf(pending.size, before.maxOfOrNull { it.replaced.size } ?: 0)), pending, paid, before, terms[id])
        }
        val cycle = card.cycle
        val since = cycle?.lastCut(today)?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
        val fees = db.cards().fee(accountId)?.let { fee -> db.plans().occurrencesOf(fee.id).filter { it.state == "pending" }.map { FeeCharge(it.id, LocalDate.parse(it.dueDate), fee.amountMinor) } }
        val aside = if (since == null) 0 else movements.filter { it.recordedAt >= since }.sumOf { PrepaidPlan.asideIn(it.prepaidPlan, accountId) }
        val book = CardBook(card.balanceMinor, charges, since?.let { db.ledger().cardSpentSince(accountId, it) } ?: 0, fees.orEmpty(), cycle, today, aside, card.cardTerms?.highestRate ?: BigDecimal.ZERO)
        return card.statement?.let { CardStatement.into(book, it, paidOfStatement(card, today)) } ?: book
    }

    /** BR-ACC-047: what the payments of [card] paid of what the user had said of its last closed statement. */
    suspend fun paidOfStatement(card: AccountEntity, today: LocalDate): Billed =
        CardStatement.paidIn(db.ledger().loweredPlans().map { it.prepaidPlan }, card.id, CardStatement.dueOn(card.cycle, today))
}
