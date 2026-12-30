package com.yourfinanceapp.app.accounts.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.planned.domain.monthlyRate
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardInstallments
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.CardTerms
import com.yourfinanceapp.rules.account.ChargedPlan
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.text.TextLimits
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the installments of a credit card are calculated with (BR-ACC-041); null while its rate is not known. */
val AccountEntity.cardTerms: CardTerms? get() = CardTerms(charging, monthlyRate() ?: return null, monthlyRate(advance = true) ?: return null, cycle)

/** A purchase or cash advance of a credit card, recorded in one installment, made [on] a day; [afterCut], when no statement of the card has it yet. */
data class DeferrablePurchase(val transactionId: String, val advance: Boolean, val on: LocalDate, val afterCut: Boolean)

/**
 * What a credit card owes without installments and can have them (FR-ACC-038): [owedMinor] of all its debt, or of its
 * [purchase]. [book] is what the card owes now.
 */
data class Deferrable(val currency: String, val terms: CardTerms, val book: CardBook, val owedMinor: Long, val purchase: DeferrablePurchase? = null) {
    /** [part] as it is of this purchase, which says by itself what it is and when it was made. */
    private fun of(part: CardPart) = if (purchase == null) part else part.copy(advance = purchase.advance, purchasedOn = purchase.on.takeUnless { purchase.advance })

    fun plan(part: CardPart): RuleResult<ChargedPlan> = CardInstallments.put(of(part), owedMinor, terms, book.today)

    /** FR-ACC-038 A2: the payment of the statement that is already closed, when [part] starts with it: the user may have made it. */
    fun closedPayment(part: CardPart): LocalDate? {
        val cycle = terms.cycle ?: return null
        val first = (plan(part.copy(monthPaid = false)) as? RuleResult.Ok)?.value?.installments?.first()?.dueDate
        return first?.takeIf { it == cycle.paymentOf(cycle.lastCut(book.today)) }
    }

    /** What the card owes with [plan]. */
    fun after(plan: ChargedPlan): CardBook = book.deferred(CardCharge(NEW, plan.installments.size, plan.installments), if (purchase?.afterCut == true) owedMinor else 0)

    private companion object {
        const val NEW = "new"
    }
}

/** What is paid each month of a plan of a card: the first ones may have less or more interest than the rest (BR-ACC-037). */
val ChargedPlan.eachMinor: Long get() = (if (terms.firstInterestFree && installments.size > 3) installments[2] else installments.first()).amountMinor

/** What the user puts in installments of the credit card [accountId]: a purchase or cash advance of it, [transactionId], or a part of what it owes, which [name] tells and [id] names. */
data class CardPartInput(val accountId: String, val part: CardPart, val transactionId: String? = null, val name: String? = null, val id: String = UUID.randomUUID().toString())

/**
 * The debt of a credit card in installments (FR-ACC-038), checked and calculated on the device exactly as the server does,
 * so it can be said without a connection. No balance changes.
 */
class CardDebtUseCases(private val db: AppDatabase, private val outbox: Outbox, private val clock: ServerClock, names: DefaultCategoryNames = DefaultCategoryNames { null }) {
    private val schedules = InstallmentSchedules(db, names)

    /** What the credit card [accountId] owes without installments, or its purchase or cash advance [transactionId]; null when nothing of it can be put in them. */
    suspend fun deferrable(accountId: String, transactionId: String? = null): Deferrable? {
        val found = try { read(accountId, transactionId, clock.now()) } catch (_: RuleStop) { return null }
        return found.takeIf { it.owedMinor > 0 }
    }

    /**
     * BR-ACC-028: what the card was created owing that nobody said how is paid yet, 0 when something of it was said. A
     * payment covers the oldest first, so what was bought later is the last to be paid (BR-ACC-034).
     */
    suspend fun unsaidDebt(accountId: String): Long {
        val card = db.ledger().account(accountId)?.takeIf { it.type == AccountType.CREDIT_CARD.code && !it.disabled && it.initialBalanceMinor < 0 } ?: return 0
        if (schedules.withoutOrigin(accountId).isNotEmpty()) return 0
        val owed = CardBooks(db).of(card.id, day(clock.now()), ZoneId.of(clock.now().zone))?.withoutInstallmentsMinor ?: return 0
        return min(-card.initialBalanceMinor, max(0, owed - db.ledger().cardSpentSince(accountId, 0)))
    }

    /** FR-ACC-038: puts it in installments, and answers with the id of its plan. */
    suspend fun put(input: CardPartInput): RuleResult<String> = write("cards.installments") { time ->
        val deferrable = read(input.accountId, input.transactionId, time)
        val name = input.name?.takeIf { input.transactionId == null }?.let { TextLimits.checkRequired(it, TextLimits.NAME, CardInstallments.RULE).orStop() }
        val plan = deferrable.plan(input.part).orStop()
        val planId = input.transactionId?.let(PlanIds::forTransaction) ?: input.id
        if (db.plans().payment(PlanIds.payment(planId)) != null) throw RuleStop(CardInstallments.RULE, "already")
        val purchase = input.transactionId?.let { db.ledger().transaction(it) }
        schedules.writeForDebt(db.ledger().account(input.accountId)!!, planId, plan, name, purchase)
        val count = plan.installments.size
        val interest = plan.terms.monthlyRate.signum() > 0
        purchase?.let { db.ledger().updateTransactionRow(it.copy(installments = count, interestFree = !interest && it.type == TransactionType.EXPENSE.code && count > 1, interestInOne = interest && count == 1)) }
        send("PutInInstallments", input.transactionId ?: planId, time) {
            put("id", input.id)
            put("accountId", input.accountId)
            put("amountMinor", input.part.amountMinor)
            put("transactionId", input.transactionId)
            put("name", name)
            put("paidMinor", input.part.paidMinor)
            put("installments", input.part.installments)
            put("advance", input.part.advance)
            put("ratePercent", input.part.ratePercent?.toPlainString())
            put("monthPaid", input.part.monthPaid)
        }
        planId
    }

    /** FR-ACC-038 A5: what the planned payment [paymentId] of a credit card holds is owed without installments again, while none of them was paid. */
    suspend fun takeBack(paymentId: String): RuleResult<String> = write("cards.take_back") { time ->
        val payment = db.plans().payment(paymentId) ?: gone()
        val planId = payment.installmentPlanId ?: gone()
        val card = db.ledger().account(payment.accountId)?.takeIf { it.type == AccountType.CREDIT_CARD.code } ?: gone()
        if (card.disabled) throw RuleStop("BR-ACC-026", "disabled")
        if (db.plans().occurrencesOf(paymentId).any { it.state != "pending" }) throw RuleStop(CardInstallments.RULE, "paid")
        val purchase = schedules.originOf(payment)
        // What lowered it has no plan to return to.
        schedules.loweredBy(card.id, paymentId).forEach { db.ledger().updateTransactionRow(it.copy(prepaidPlan = null)) }
        schedules.forget(planId)
        // Read again: a refund or a payment ahead can be the same movement.
        purchase?.let { db.ledger().transaction(it.id) }?.let { db.ledger().updateTransactionRow(it.copy(installments = 1, interestFree = false, interestInOne = false)) }
        send("TakeBackInstallments", purchase?.id ?: planId, time) { put("id", planId) }
        planId
    }

    suspend fun today(): LocalDate = day(clock.now())

    private fun day(time: RecordedTime): LocalDate = time.instant.atZone(ZoneId.of(time.zone)).toLocalDate()

    private suspend fun read(accountId: String, transactionId: String?, time: RecordedTime): Deferrable {
        val card = db.ledger().account(accountId) ?: gone()
        if (card.ownerId != null) throw RuleStop("BR-SHR-001", "not_owner")
        if (card.type != AccountType.CREDIT_CARD.code) throw RuleStop(CardInstallments.RULE, "credit_card_only")
        if (card.disabled) throw RuleStop("BR-ACC-026", "disabled")
        val terms = card.cardTerms ?: throw RuleStop(CardInstallments.RULE, "rate")
        val today = day(time)
        val book = CardBooks(db).of(accountId, today, ZoneId.of(time.zone)) ?: gone()
        if (transactionId == null) return Deferrable(card.currency, terms, book, book.withoutInstallmentsMinor)
        val purchase = db.ledger().transaction(transactionId)?.takeIf { it.isSpentOn(accountId) } ?: gone()
        if (Transactions.hasPlan(purchase.installments, purchase.interestInOne)) throw RuleStop(CardInstallments.RULE, "already")
        // A payment covers the oldest first (BR-ACC-034), so what was bought later is still owed.
        val left = book.withoutInstallmentsMinor - db.ledger().cardSpentSince(accountId, purchase.happenedAt + 1)
        val on = Instant.ofEpochMilli(purchase.happenedAt).atZone(ZoneId.of(purchase.recordedZone)).toLocalDate()
        return Deferrable(
            card.currency, terms, book, min(purchase.amountMinor - purchase.refundedMinor, max(0, left)),
            DeferrablePurchase(transactionId, purchase.type == TransactionType.TRANSFER.code, on, card.cycle?.let { on > it.lastCut(today) } ?: false),
        )
    }

    private fun TransactionEntity.isSpentOn(cardId: String) = !deleted && (type == TransactionType.EXPENSE.code && accountId == cardId || type == TransactionType.TRANSFER.code && sourceAccountId == cardId)

    private fun gone(): Nothing = throw RuleStop("BR-XCT-008", "not_found")

    /** One local transaction: a refusal leaves nothing written. */
    private suspend fun write(where: String, block: suspend (RecordedTime) -> String): RuleResult<String> = safely(where) {
        val time = clock.now()
        try { RuleResult.ok(db.withTransaction { block(time) }) } catch (e: RuleStop) { e.result }
    }

    private suspend fun send(type: String, entityId: String, time: RecordedTime, payload: JsonObjectBuilder.() -> Unit) = outbox.enqueue(type, entityId, buildJsonObject(payload), time)
}
