package com.yourfinanceapp.app.accounts.domain

import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.planned.domain.PendingInstallments
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.Bought
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardMovement
import com.yourfinanceapp.rules.account.CardPeriod
import com.yourfinanceapp.rules.account.CardPeriods
import com.yourfinanceapp.rules.account.CardRefund
import com.yourfinanceapp.rules.account.CardRefunds
import com.yourfinanceapp.rules.account.CardStatement
import com.yourfinanceapp.rules.account.LoweredPlan
import com.yourfinanceapp.rules.account.PlanStart
import com.yourfinanceapp.rules.card.FeeCharge
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionOrigin
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * An expense of a credit card some of whose money can come back (BR-TRX-031): what its card owes, [book], the charge of its
 * installments, null when it never had them, and what of it was charged without them and did not come back.
 */
class CardExpense(val book: CardBook, private val chargeId: String?, private val bought: Bought) {
    fun back(amountMinor: Long): RuleResult<CardRefund> = CardRefunds.of(book, amountMinor, chargeId, bought)
}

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
        val plans = db.plans().paymentsOfAccount(accountId).filter { it.installmentPlanId != null }.associateBy { it.id }
        val charges = db.plans().installmentsOf(accountId).groupBy { it.plannedPaymentId }.mapNotNull { (id, rows) ->
            fun those(state: String) = rows.filter { it.state == state }.mapIndexed(PendingInstallments::installment)
            val pending = those("pending").ifEmpty { return@mapNotNull null }
            val paid = those("confirmed")
            val before = lowered[id].orEmpty()
            // Any other part of its debt (BR-ACC-041) was in as many as it had before a payment ahead left it in fewer.
            CardCharge(id, recordedIn[id] ?: (paid.size + maxOf(pending.size, before.maxOfOrNull { it.replaced.size } ?: 0)), pending, paid, before, plans[id]?.terms)
        }
        val fees = db.cards().fee(accountId)?.let { fee -> db.plans().occurrencesOf(fee.id).filter { it.state == "pending" }.map { FeeCharge(it.id, LocalDate.parse(it.dueDate), fee.amountMinor) } }
        val (statement, afterCut) = periods(card, today, zone, movements.filter { it.origin == TransactionOrigin.INSTALLMENT.code }, plans)
        val book = CardBook(
            card.balanceMinor, charges, afterCut, fees.orEmpty(), card.cycle, today, statement, card.cardTerms?.highestRate ?: BigDecimal.ZERO,
            cycleSince = card.cycleSince?.let(LocalDate::parse),
        )
        return card.statement?.let { CardStatement.into(book, it, paidOfStatement(card, today)) } ?: book
    }

    /** The expense [id] as something of it can come back [today]; null when it is not of a credit card. */
    suspend fun expense(id: String, today: LocalDate, zone: ZoneId): CardExpense? {
        val expense = db.ledger().transaction(id) ?: return null
        val book = expense.accountId?.let { of(it, today, zone) } ?: return null
        val plan = db.plans().payment(PlanIds.payment(PlanIds.forTransaction(id)))
        // Until it is downloaded, a purchase in installments has all of it in them.
        val planned = plan?.let { it.planPrincipalMinor ?: expense.amountMinor } ?: 0
        val without = CardRefunds.leftWithout(expense.amountMinor, planned, db.ledger().refundsOf(id).map { it.amountMinor to it.prepaidPlan })
        return CardExpense(book, plan?.id, Bought(Instant.ofEpochMilli(expense.happenedAt).atZone(zone).toLocalDate(), without))
    }

    /** BR-ACC-038: what happened to [card] in its last closed statement and, second, since its last cut. [paid] are the payments of whole cards. */
    private suspend fun periods(card: AccountEntity, today: LocalDate, zone: ZoneId, paid: List<TransactionEntity>, plans: Map<String, PlannedPaymentEntity>): Pair<CardPeriod, CardPeriod> {
        val since = CardPeriods.since(card.cycle, today) ?: return CardPeriod() to CardPeriod()
        fun day(movement: TransactionEntity) = Instant.ofEpochMilli(movement.happenedAt).atZone(zone).toLocalDate()
        val movements = db.ledger().cardMovementsSince(card.id, since.atStartOfDay(zone).toInstant().toEpochMilli()).map { t ->
            val into = t.destinationAccountId == card.id
            CardMovement(
                t.id, day(t), t.destinationAmountMinor?.takeIf { into } ?: t.amountMinor, entered = into || t.type == TransactionType.INCOME.code,
                of = t.originRef.takeIf { TransactionOrigin.fromCode(t.origin).givesBack }, kept = t.prepaidPlan,
            )
        }
        val purchases = db.ledger().inInstallmentsOf(card.id).associateBy { PlanIds.payment(PlanIds.forTransaction(it.id)) }
        // Until it is downloaded, a purchase in installments has all of it in them.
        val starts = purchases.map { (id, t) -> PlanStart(day(t), plans[id]?.planPrincipalMinor ?: t.amountMinor, of = t.id) } +
            plans.values.filter { it.id !in purchases && it.planStartOn != null }.map { PlanStart(LocalDate.parse(it.planStartOn), it.planPrincipalMinor ?: 0) }
        return CardPeriods.of(card.id, card.cycle, today, movements, paid.map { day(it) to it.prepaidPlan!! }, starts)
    }

    /** BR-ACC-047: what the payments of [card] paid of what the user had said of its last closed statement. */
    suspend fun paidOfStatement(card: AccountEntity, today: LocalDate): Billed =
        CardStatement.paidIn(db.ledger().loweredPlans().map { it.prepaidPlan }, card.id, CardStatement.dueOn(card.cycle, today))
}
