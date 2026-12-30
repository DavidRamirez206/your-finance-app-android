package com.yourfinanceapp.app.accounts.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.planned.domain.StoredPlan
import com.yourfinanceapp.app.planned.domain.monthlyRate
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardInstallments
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.CardPlans
import com.yourfinanceapp.rules.account.CardTerms
import com.yourfinanceapp.rules.account.CardUse
import com.yourfinanceapp.rules.account.ChargedPlan
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.account.NewTerm
import com.yourfinanceapp.rules.account.PlanChange
import com.yourfinanceapp.rules.account.PlanInCourse
import com.yourfinanceapp.rules.account.TermChange
import com.yourfinanceapp.rules.interest.Installment
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.text.TextLimits
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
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

/**
 * A plan of a credit card that can be paid in other installments (FR-ACC-039): [charge] is it in [book], what the card
 * owes now. [afterCut]: its purchase was made after the last cut, so no statement has it yet.
 */
data class Changeable(val currency: String, val terms: CardTerms, val book: CardBook, val charge: CardCharge, val plan: PlanInCourse, private val afterCut: Boolean = false) {
    /** What was already charged, or is overdue: it stays as it is. */
    val stays: List<Installment> get() = plan.split(terms.cycle, book.today).first
    /** What can change. */
    val left: List<Installment> get() = leftOf(plan)
    /** The monthly rate it has, or the one it would have with interest. */
    val rate: BigDecimal get() = plan.terms.monthlyRate.takeIf { it.signum() > 0 } ?: if (plan.use == CardUse.ADVANCE) terms.advances else terms.purchases
    /** FR-ACC-038 A5: while none was paid, it can be owed without installments again. */
    val returnable: Boolean get() = plan.paid.isEmpty()

    /** What no statement has charged yet of [plan], this one or what it becomes. */
    fun leftOf(plan: PlanInCourse): List<Installment> = plan.split(terms.cycle, book.today).second

    fun change(said: InstallmentsChange): RuleResult<PlanChange> = CardPlans.change(plan, said, terms, book.today)

    /** How much more interest there is with [change]; below 0, how much is saved. */
    fun extraInterest(change: PlanChange): Long = change.plan.pending.sumOf { it.interestMinor } - plan.pending.sumOf { it.interestMinor }

    /** What the card owes with [change]. */
    fun after(change: PlanChange): CardBook = if (change.none) book.takenBack(charge, afterCut) else book.changed(charge.copy(pending = change.plan.pending))
}

/**
 * All that a credit card owes (FR-ACC-040): its [plans] in course, by the id of their planned payment, and what it owes
 * without installments, as [book] says.
 */
data class WholeDebt(val currency: String, val terms: CardTerms, val book: CardBook, val plans: Map<String, PlanInCourse>) {
    fun term(said: TermChange): RuleResult<NewTerm> = CardPlans.newTerm(plans.values.toList(), book.withoutInstallmentsMinor, book.afterCutMinor, said, terms, book.today)

    /** What is paid each month with [term]: its parts add up to a single debt. */
    fun months(term: NewTerm): List<Installment> =
        (term.plans.flatMap { it.pending } + term.rest?.installments.orEmpty()).groupBy { YearMonth.from(it.dueDate) }.toSortedMap().values.mapIndexed { i, rows ->
            Installment(i + 1, rows.minOf { it.dueDate }, rows.sumOf { it.principalMinor }, rows.sumOf { it.interestMinor })
        }

    /** Whether part of it has no interest now, and starts to pay it with [term]. */
    fun startsInterest(term: NewTerm): Boolean =
        term.terms.monthlyRate.signum() > 0 && (term.rest != null || plans.values.any { it.pending.isNotEmpty() && it.terms.monthlyRate.signum() == 0 })

    /** How much more interest there is with [term]; below 0, how much is saved. */
    fun extraInterest(term: NewTerm): Long = months(term).sumOf { it.interestMinor } - book.charges.sumOf { it.leftInterestMinor }

    /** What the card owes with [term]. */
    fun after(term: NewTerm): CardBook {
        val now = plans.keys.zip(term.plans).toMap()
        val changed = book.copy(charges = book.charges.map { it.copy(pending = now.getValue(it.id).pending) })
        return term.rest?.let { changed.deferred(CardCharge("new", it.installments.size, it.installments), book.afterCutMinor) } ?: changed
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
        schedules.writeForDebt(db.ledger().account(input.accountId)!!, planId, plan, name, input.transactionId?.let { db.ledger().transaction(it) })
        input.transactionId?.let { say(it, plan.installments.size, interest = plan.terms.monthlyRate.signum() > 0) }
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
        cardOf(payment.accountId, CardInstallments.RULE)
        if (db.plans().occurrencesOf(paymentId).any { it.state != "pending" }) throw RuleStop(CardInstallments.RULE, "paid")
        val purchase = schedules.originOf(payment)
        dissolve(payment, purchase)
        send("TakeBackInstallments", purchase?.id ?: planId, time) { put("id", planId) }
        planId
    }

    /** FR-ACC-039: what the planned payment [paymentId] has in installments and what can change of it; null when it is of no enabled credit card of the user, or nothing of it is pending. */
    suspend fun changeable(paymentId: String): Changeable? = try { inCourse(paymentId, clock.now()).second } catch (_: RuleStop) { null }

    /** FR-ACC-039, BR-ACC-042: what no closed statement has charged yet of it is paid as the user [said]. */
    suspend fun change(paymentId: String, said: InstallmentsChange): RuleResult<String> = write("cards.change") { time ->
        val (stored, view) = inCourse(paymentId, time)
        val change = view.change(said).orStop()
        val planId = stored.payment.installmentPlanId!!
        if (change.none) dissolve(stored.payment, stored.origin)
        else {
            if (change.plan != stored.plan) schedules.change(stored, change.plan)
            if (change.whole) stored.origin?.let { say(it.id, change.plan.pending.size, interest = change.plan.terms.monthlyRate.signum() > 0) }
        }
        send("ChangeInstallments", stored.origin?.id ?: planId, time) {
            put("id", planId)
            put("installments", said.installments)
            put("interest", said.interest)
            put("ratePercent", said.ratePercent?.toPlainString())
        }
        planId
    }

    /** FR-ACC-040: all that the credit card [accountId] owes; null when it owes nothing, it is not an enabled one of the user, or the device does not know yet how all of it is charged. */
    suspend fun whole(accountId: String): WholeDebt? = try { whole(accountId, clock.now()).second.takeIf { it.book.cost.owedMinor > 0 } } catch (_: RuleStop) { null }

    /** FR-ACC-040, BR-ACC-043: all of it is paid in a new term, as the user [said]. [part] is the id of what has no installments. */
    suspend fun putInNewTerm(accountId: String, said: TermChange, part: String): RuleResult<String> = write("cards.new_term") { time ->
        val (stored, debt) = whole(accountId, time)
        if (db.plans().payment(PlanIds.payment(part)) != null) throw RuleStop(CardPlans.TERM, "already")
        val term = debt.term(said).orStop()
        stored.zip(term.plans).filter { (before, now) -> now != before.plan }.forEach { (before, now) ->
            schedules.change(before, now)
            if (now.paid.isEmpty()) before.origin?.let { say(it.id, now.pending.size, interest = now.terms.monthlyRate.signum() > 0) }
        }
        term.rest?.let { schedules.writeForDebt(db.ledger().account(accountId)!!, part, it, name = null, purchase = null) }
        send("DeferCardDebt", accountId, time) {
            put("accountId", accountId)
            put("id", part)
            put("installments", said.installments)
            put("ratePercent", said.ratePercent?.toPlainString())
        }
        part
    }

    private suspend fun whole(accountId: String, time: RecordedTime): Pair<List<StoredPlan>, WholeDebt> {
        val card = cardOf(accountId, CardPlans.TERM)
        val stored = schedules.inCourse(card.id)
        val book = CardBooks(db).of(card.id, day(time), ZoneId.of(time.zone)) ?: gone()
        val plans = stored.associate { it.payment.id to it.plan }
        // The rate of a plan from before the device kept it arrives with the next synchronization.
        val terms = card.cardTerms?.takeIf { book.charges.all { it.id in plans } } ?: throw RuleStop(CardPlans.TERM, "rate")
        return stored to WholeDebt(card.currency, terms, book, plans)
    }

    /** What [payment] holds is owed without installments again, and its [purchase] is in one. */
    private suspend fun dissolve(payment: PlannedPaymentEntity, purchase: TransactionEntity?) {
        // What lowered it has no plan to return to.
        schedules.loweredBy(payment.accountId, payment.id).forEach { db.ledger().updateTransactionRow(it.copy(prepaidPlan = null)) }
        schedules.forget(payment.installmentPlanId!!)
        purchase?.let { say(it.id, installments = 1, interest = false) }
    }

    /** What the purchase or cash advance [id] says of its installments: only a purchase in several is free of interest, and only one in a single one has it apart (BR-TRX-032). */
    private suspend fun say(id: String, installments: Int, interest: Boolean) {
        val it = db.ledger().transaction(id) ?: return
        db.ledger().updateTransactionRow(it.copy(installments = installments, interestFree = !interest && it.type == TransactionType.EXPENSE.code && installments > 1, interestInOne = interest && installments == 1))
    }

    private suspend fun inCourse(paymentId: String, time: RecordedTime): Pair<StoredPlan, Changeable> {
        val payment = db.plans().payment(paymentId)?.takeIf { it.installmentPlanId != null } ?: gone()
        val card = cardOf(payment.accountId, CardPlans.CHANGE)
        val stored = schedules.inCourse(card.id).firstOrNull { it.payment.id == paymentId } ?: gone()
        val today = day(time)
        val book = CardBooks(db).of(card.id, today, ZoneId.of(time.zone)) ?: gone()
        val charge = book.charges.firstOrNull { it.id == paymentId } ?: gone()
        val afterCut = stored.origin?.let(::dayOf)?.let { on -> card.cycle?.let { on > it.lastCut(today) } } ?: false
        return stored to Changeable(card.currency, card.cardTerms ?: throw RuleStop(CardPlans.CHANGE, "rate"), book, charge, stored.plan, afterCut)
    }

    /** The enabled credit card [id] of the user; a violation of [rule] when it is another account. */
    private suspend fun cardOf(id: String, rule: String): AccountEntity {
        val card = db.ledger().account(id) ?: gone()
        if (card.ownerId != null) throw RuleStop("BR-SHR-001", "not_owner")
        if (card.type != AccountType.CREDIT_CARD.code) throw RuleStop(rule, "credit_card_only")
        if (card.disabled) throw RuleStop("BR-ACC-026", "disabled")
        return card
    }

    suspend fun today(): LocalDate = day(clock.now())

    private fun day(time: RecordedTime): LocalDate = time.instant.atZone(ZoneId.of(time.zone)).toLocalDate()

    private suspend fun read(accountId: String, transactionId: String?, time: RecordedTime): Deferrable {
        val card = cardOf(accountId, CardInstallments.RULE)
        val terms = card.cardTerms ?: throw RuleStop(CardInstallments.RULE, "rate")
        val today = day(time)
        val book = CardBooks(db).of(accountId, today, ZoneId.of(time.zone)) ?: gone()
        if (transactionId == null) return Deferrable(card.currency, terms, book, book.withoutInstallmentsMinor)
        val purchase = db.ledger().transaction(transactionId)?.takeIf { it.isSpentOn(accountId) } ?: gone()
        if (Transactions.hasPlan(purchase.installments, purchase.interestInOne)) throw RuleStop(CardInstallments.RULE, "already")
        // A payment covers the oldest first (BR-ACC-034), so what was bought later is still owed.
        val left = book.withoutInstallmentsMinor - db.ledger().cardSpentSince(accountId, purchase.happenedAt + 1)
        val on = dayOf(purchase)
        return Deferrable(
            card.currency, terms, book, min(purchase.amountMinor - purchase.refundedMinor, max(0, left)),
            DeferrablePurchase(transactionId, purchase.type == TransactionType.TRANSFER.code, on, card.cycle?.let { on > it.lastCut(today) } ?: false),
        )
    }

    /** The day it was made, where the user was. */
    private fun dayOf(movement: TransactionEntity): LocalDate = Instant.ofEpochMilli(movement.happenedAt).atZone(ZoneId.of(movement.recordedZone)).toLocalDate()

    private fun TransactionEntity.isSpentOn(cardId: String) = !deleted && (type == TransactionType.EXPENSE.code && accountId == cardId || type == TransactionType.TRANSFER.code && sourceAccountId == cardId)

    private fun gone(): Nothing = throw RuleStop("BR-XCT-008", "not_found")

    /** One local transaction: a refusal leaves nothing written. */
    private suspend fun write(where: String, block: suspend (RecordedTime) -> String): RuleResult<String> = safely(where) {
        val time = clock.now()
        try { RuleResult.ok(db.withTransaction { block(time) }) } catch (e: RuleStop) { e.result }
    }

    private suspend fun send(type: String, entityId: String, time: RecordedTime, payload: JsonObjectBuilder.() -> Unit) = outbox.enqueue(type, entityId, buildJsonObject(payload), time)
}
