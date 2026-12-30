package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardPlans
import com.yourfinanceapp.rules.account.CardTerms
import com.yourfinanceapp.rules.account.CardUse
import com.yourfinanceapp.rules.account.ChargedPlan
import com.yourfinanceapp.rules.account.PaidCharge
import com.yourfinanceapp.rules.account.PlanInCourse
import com.yourfinanceapp.rules.planned.OccurrenceIds
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.rules.interest.Amortization
import com.yourfinanceapp.rules.interest.Installment
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PlanTerms
import com.yourfinanceapp.rules.interest.PrepaidPlan
import com.yourfinanceapp.rules.interest.PlanNames
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.interest.Rates
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** BR-ACC-012, DEC-173: what the account charges each month, for purchases or for cash advances; null without a rate or its type. */
fun AccountEntity.monthlyRate(advance: Boolean = false): BigDecimal? {
    val rate = interestRate?.let(::BigDecimal)?.let { com.yourfinanceapp.rules.account.Accounts.cardRate(it, cashAdvanceRate?.let(::BigDecimal), advance) } ?: return null
    return Rates.monthly(rate, RateType.entries.firstOrNull { it.code == rateType } ?: return null)
}

/** The day it was made, where the user was. */
val TransactionEntity.happenedOn: LocalDate get() = Instant.ofEpochMilli(happenedAt).atZone(ZoneId.of(recordedZone)).toLocalDate()

/**
 * The planned payment and occurrences of an installment plan, calculated on the device exactly as the
 * server does (FR-ACC-014, FR-ACC-015, BR-PLN-011, BR-PLN-014), so they exist while offline. Callers run
 * inside their own local transaction.
 */
class InstallmentSchedules(private val db: AppDatabase, private val names: DefaultCategoryNames) {

    /** The plan of a credit card purchase, a cash advance or money borrowed from a loan account; on a card, in one installment only what has interest has one (BR-TRX-032). */
    suspend fun replaceForTransaction(transaction: TransactionEntity) {
        val planId = PlanIds.forTransaction(transaction.id)
        remove(planId)
        if (transaction.deleted) return
        val card = db.ledger().account((transaction.accountId ?: transaction.sourceAccountId)!!) ?: return
        val advance = transaction.type == "transfer"
        val start = transaction.happenedOn
        // BR-DBT-011: money borrowed from a bank loan is repaid in fixed installments over the loan's term.
        if (advance && card.type == AccountType.LOAN.code) {
            val rate = card.monthlyRate() ?: return
            write(planId, card, name(card, transaction), Amortization.fixedInstallment(transaction.amountMinor, card.termMonths ?: return, rate, start), PlanTerms(rate), start)
            return
        }
        if (!com.yourfinanceapp.rules.ledger.Transactions.hasPlan(transaction.installments, transaction.interestInOne)) return
        // DEC-173: a cash advance uses the card's cash advance rate when it has one.
        val terms = if (transaction.interestFree) PlanTerms(BigDecimal.ZERO) else card.charging.terms(card.monthlyRate(advance) ?: return, advance)
        write(planId, card, name(card, transaction), Amortization.card(transaction.amountMinor, transaction.installments, terms, start, card.cycle), terms, start)
    }

    /**
     * The plans of the credit card [accountId] with what can still change of them (BR-ACC-037, BR-ACC-042), but for those
     * whose rate the device does not have yet.
     */
    suspend fun inCourse(accountId: String): List<StoredPlan> {
        val origins = db.ledger().inInstallmentsOf(accountId).associateBy { PlanIds.forTransaction(it.id) }
        val lowered = db.ledger().loweredPlans().flatMap { t -> PrepaidPlan.lowered(t.prepaidPlan).map { t.id to it } }.groupBy { it.second.paymentId }
        return db.plans().paymentsOfAccount(accountId).filter { it.installmentPlanId != null }.mapNotNull { payment ->
            val terms = payment.terms ?: return@mapNotNull null
            val (pending, done) = db.plans().occurrencesOf(payment.id).partition { it.state == "pending" }
            val origin = origins[payment.installmentPlanId]
            val by = lowered[payment.id].orEmpty()
            StoredPlan(
                payment, origin, by,
                PlanInCourse(
                    terms, pending.mapIndexed(PendingInstallments::installment), done.map { LocalDate.parse(it.dueDate) },
                    origin?.let { CardUse.of(advance = it.type == "transfer", abroad = false) }, by.map { it.second.installments }, origin?.happenedOn,
                ),
            )
        }
    }

    /**
     * [now] is what [before] becomes, exactly as the server does it: how it is charged, what is pending and what each
     * payment ahead or refund that lowered it gives back. What was paid stays.
     */
    suspend fun change(before: StoredPlan, now: PlanInCourse) {
        db.plans().upsertPayment(before.payment.copy(planRate = now.terms.monthlyRate.toPlainString(), planMethod = now.terms.method.code, planFirstInterestFree = now.terms.firstInterestFree))
        before.lowered.zip(now.replaced).forEach { (movement, installments) ->
            val (transactionId, prepaid) = movement
            keepAgain(transactionId) { if (it == prepaid) it.copy(amountMinor = installments.first().amountMinor, installments = installments) else it }
        }
        if (now.pending.isNotEmpty()) PendingInstallments(db).replace(before.payment.id, now.pending.first().amountMinor, now.pending)
    }

    /** What the movement [transactionId] gives back when it is deleted, each plan as [now] makes it; one that is null no longer returns. */
    private suspend fun keepAgain(transactionId: String, now: (PrepaidPlan) -> PrepaidPlan?) {
        // Read again: the payment of a whole card gives back several plans, and another one may have changed.
        val movement = db.ledger().transaction(transactionId) ?: return
        db.ledger().updateTransactionRow(movement.copy(prepaidPlan = PrepaidPlan.encode(PrepaidPlan.decode(movement.prepaidPlan).mapNotNull(now))))
    }

    /** What lowered the installments of [paymentId], which are no more, has no plan to return to. */
    suspend fun forgetLowered(paymentId: String) = db.ledger().loweredPlans().filter { t -> PrepaidPlan.decode(t.prepaidPlan).any { it.paymentId == paymentId } }
        .forEach { movement -> keepAgain(movement.id) { it.takeIf { kept -> kept.paymentId != paymentId } } }

    /** BR-ACC-037: those with interest are charged as [charging] says. */
    suspend fun chargeAgain(accountId: String, charging: CardCharging) {
        for (stored in inCourse(accountId)) {
            val now = stored.plan.charged(charging)
            if (now != stored.plan && (now.pending.isNotEmpty() || now.replaced.isNotEmpty())) change(stored, now)
        }
    }

    /**
     * FR-ACC-041: the credit card [accountId] charged as [before] says and does as [now] from [today] on: its plans have its new
     * days and, when it is for what is [pendingToo], its new rate.
     */
    suspend fun follow(accountId: String, before: CardTerms, now: CardTerms, pendingToo: Boolean, today: LocalDate) {
        if (now == before) return
        for (stored in inCourse(accountId)) {
            val plan = CardPlans.follow(stored.plan, before, now, pendingToo, today)
            if (plan != stored.plan) change(stored, plan)
        }
    }

    suspend fun removeForTransaction(transactionId: String) = remove(PlanIds.forTransaction(transactionId))

    /** BR-PLN-014: the planned payment follows the note or category of its purchase. */
    suspend fun renameForTransaction(transaction: TransactionEntity) {
        val paymentId = PlanIds.payment(PlanIds.forTransaction(transaction.id))
        val card = db.ledger().account((transaction.accountId ?: transaction.sourceAccountId) ?: return) ?: return
        if (db.plans().payment(paymentId) != null) db.plans().rename(paymentId, name(card, transaction))
    }

    /** The plan of the debt a loan or mortgage account has before any transaction; [start] is used for a new plan. */
    suspend fun replaceForAccount(account: AccountEntity, start: LocalDate) {
        val planId = PlanIds.forAccount(account.id)
        // An existing plan keeps its start: its first installment is one month after it.
        val since = db.plans().occurrencesOf(PlanIds.payment(planId)).firstOrNull()?.let { LocalDate.parse(it.dueDate).minusMonths(1) } ?: start
        removeForAccount(account.id)
        val type = AccountType.fromCode(account.type)
        val debt = -account.initialBalanceMinor
        if (type != AccountType.LOAN && type != AccountType.MORTGAGE || debt <= 0) return
        val monthlyRate = account.monthlyRate() ?: return
        write(planId, account, PlanNames.of(account.name), Amortization.fixedInstallment(debt, account.termMonths ?: return, monthlyRate, since), PlanTerms(monthlyRate), since)
    }

    /** The plans of the debt that [accountId] was created with, one of a loan or mortgage or the parts of a credit card (BR-ACC-041). */
    suspend fun removeForAccount(accountId: String) = withoutOrigin(accountId).forEach { remove(it.installmentPlanId!!) }

    /** The installments of [accountId] that come from no movement; never those of a bank loan, which are of its debt (BR-DBT-020). */
    suspend fun withoutOrigin(accountId: String): List<PlannedPaymentEntity> {
        val plans = db.plans().paymentsOfAccount(accountId).filter { it.installmentPlanId != null }.ifEmpty { return emptyList() }
        val origins = db.ledger().transactionIdsOf(accountId).map(PlanIds::forTransaction).toSet()
        return plans.filter { it.installmentPlanId !in origins && PendingInstallments(db).loanOf(it) == null }
    }

    /** The purchase or cash advance of a credit card that [payment] pays; null for another part of its debt. */
    suspend fun originOf(payment: PlannedPaymentEntity): TransactionEntity? = db.ledger().inInstallmentsOf(payment.accountId).firstOrNull { PlanIds.forTransaction(it.id) == payment.installmentPlanId }

    /** BR-ACC-041: [plan], what [card] owed without installments until [today], or its [purchase]; [name], what the user called it. */
    suspend fun writeForDebt(card: AccountEntity, planId: String, plan: ChargedPlan, name: String?, purchase: TransactionEntity?, today: LocalDate) =
        write(planId, card, name ?: if (purchase == null) PlanNames.of(card.name) else name(card, purchase), plan.installments, plan.terms, today, nameAuto = name == null)

    suspend fun forget(planId: String) = remove(planId)

    /** The note or, without one, the name of the category: the catalog's in the current language for a default one. */
    private suspend fun name(card: AccountEntity, transaction: TransactionEntity): String =
        PlanNames.of(card.name, transaction.note ?: transaction.categoryId?.let { id -> db.ledger().category(id)?.let(names::nameOf) })

    /**
     * BR-PLN-014: writes again every automatic name, after something they are made of changed: the
     * language, or the name of a category or an account. Names the user edited stay.
     */
    suspend fun refreshNames() {
        for (payment in db.plans().automaticallyNamed()) {
            val account = db.ledger().account(payment.accountId) ?: continue
            val purchase = db.ledger().transactions(db.ledger().transactionIdsOf(payment.accountId)).firstOrNull { PlanIds.forTransaction(it.id) == payment.installmentPlanId }
            val name = if (purchase == null) PlanNames.of(account.name) else name(account, purchase)
            if (name != payment.name) db.plans().rename(payment.id, name)
        }
    }

    /** DEC-172: the installments of a bank loan, paid from the account the money arrived at, named after the bank. */
    suspend fun writeForDebt(planId: String, account: AccountEntity, bank: String, installments: List<Installment>, monthlyRate: BigDecimal, today: LocalDate) =
        write(planId, account, bank, installments, PlanTerms(monthlyRate), today)

    suspend fun removeForDebt(debt: com.yourfinanceapp.app.core.db.DebtEntity) = remove(PlanIds.forTransaction(debt.planOrigin))

    private suspend fun remove(planId: String) {
        val paymentId = PlanIds.payment(planId)
        db.plans().deleteOccurrencesOf(paymentId)
        db.plans().deletePayment(paymentId)
    }

    private suspend fun write(planId: String, account: AccountEntity, name: String, installments: List<Installment>, terms: PlanTerms, start: LocalDate, nameAuto: Boolean = true) {
        val first = installments.first()
        val paymentId = PlanIds.payment(planId)
        db.plans().upsertPayment(
            PlannedPaymentEntity(
                id = paymentId, type = "expense", name = name, categoryId = db.ledger().categoryIdByKey(INTEREST_CATEGORY), accountId = account.id,
                amountMinor = first.amountMinor, currency = account.currency,
                paymentMethod = PaymentMethod.BANK_TRANSFER.code, paymentDate = first.dueDate.toString(), installmentPlanId = planId, nameAuto = nameAuto,
                planRate = terms.monthlyRate.toPlainString(), planMethod = terms.method.code, planFirstInterestFree = terms.firstInterestFree,
                planStartOn = start.toString(), planPrincipalMinor = installments.sumOf { it.principalMinor },
            ),
        )
        for (installment in installments) {
            db.plans().upsertOccurrence(
                OccurrenceEntity(
                    id = OccurrenceIds.of(paymentId, installment.dueDate), plannedPaymentId = paymentId, dueDate = installment.dueDate.toString(),
                    principalMinor = installment.principalMinor, interestMinor = installment.interestMinor, insuranceMinor = installment.insuranceMinor,
                ),
            )
        }
    }

    companion object {
        const val INTEREST_CATEGORY = "financial_expenses_loans_interest"
        const val INSURANCE_CATEGORY = "financial_expenses_insurance"
    }
}

/** The [plan] of a credit card as the device keeps it: its [payment], the purchase or cash advance it is of, when it has one, and the movements that [lowered] it, each with what it gives back. */
class StoredPlan(val payment: PlannedPaymentEntity, val origin: TransactionEntity?, val lowered: List<Pair<String, PrepaidPlan>>, val plan: PlanInCourse)

/** The installments of a plan still to be paid, and what a payment ahead does to them (BR-ACC-029), exactly as the server does. */
class PendingInstallments(private val db: AppDatabase) {
    /** By date; [Installment.number] counts them from the next one. */
    suspend fun of(paymentId: String): List<Installment> = db.plans().occurrencesOf(paymentId).filter { it.state == "pending" }.mapIndexed(::installment)

    /** What is pending becomes [installments], and the planned payment shows [amountMinor]; runs inside the caller's local transaction. */
    suspend fun replace(paymentId: String, amountMinor: Long, installments: List<Installment>) {
        val payment = db.plans().payment(paymentId) ?: return
        val existing = db.plans().occurrencesOf(paymentId).associateBy { it.id }
        val wanted = installments.associateBy { OccurrenceIds.of(paymentId, it.dueDate) }
        val lastBefore = existing.values.filter { it.state == "pending" }.maxOfOrNull { it.dueDate }
        for (gone in existing.values.filter { it.state == "pending" && it.id !in wanted }) db.plans().deleteOccurrence(gone.id)
        for ((id, installment) in wanted) {
            db.plans().upsertOccurrence(
                OccurrenceEntity(
                    id = id, plannedPaymentId = paymentId, dueDate = installment.dueDate.toString(), principalMinor = installment.principalMinor,
                    interestMinor = installment.interestMinor, insuranceMinor = installment.insuranceMinor, version = existing[id]?.version ?: 0,
                ),
            )
        }
        db.plans().upsertPayment(payment.copy(amountMinor = amountMinor))
        // BR-DBT-015: a bank loan is due with its last installment, unless the user chose another date.
        val last = installments.lastOrNull()?.dueDate?.toString() ?: return
        loanOf(payment)?.takeIf { it.dueDate == lastBefore }?.let { db.debts().upsert(it.copy(dueDate = last)) }
    }

    /** DEC-172: the bank loan the plan repays; null for one of a debt account. */
    suspend fun loanOf(payment: PlannedPaymentEntity): com.yourfinanceapp.app.core.db.DebtEntity? = db.planning().debts().firstOrNull {
        it.source == com.yourfinanceapp.rules.debt.DebtSource.BANK_LOAN.code && PlanIds.forTransaction(it.planOrigin) == payment.installmentPlanId
    }

    /**
     * BR-ACC-044: what the payment of a whole card, whose main movement is [transactionId], does to a plan: the installments that
     * it paid are confirmed, with what the bank charged in them (BR-ACC-046), and, when the rest are no longer those that there
     * were, they change. Returns what it gives back when the payment is deleted.
     */
    suspend fun pay(paid: PaidCharge, transactionId: String, interestRate: String?): List<PrepaidPlan> {
        val shown = db.plans().payment(paid.id)!!.amountMinor
        val replaced = paid.replaced?.let { replaced ->
            replace(paid.id, paid.left.firstOrNull()?.amountMinor ?: shown, (paid.pays + paid.left).sortedBy { it.dueDate })
            PrepaidPlan(paid.id, shown, replaced)
        }
        val pays = paid.pays.associateBy { it.dueDate.toString() }
        for (occurrence in db.plans().occurrencesOf(paid.id).filter { it.state == "pending" }) {
            val installment = pays[occurrence.dueDate] ?: continue
            db.plans().upsertOccurrence(
                occurrence.with(installment).copy(state = "confirmed", transactionId = transactionId, effectiveRate = interestRate.takeIf { installment.interestMinor > 0 }),
            )
        }
        return listOfNotNull(replaced, paid.calculated.takeIf { it.isNotEmpty() }?.let { PrepaidPlan(paid.id, shown, it, PrepaidPlan.Kind.BILLED) })
    }

    private fun OccurrenceEntity.with(installment: Installment) = copy(principalMinor = installment.principalMinor, interestMinor = installment.interestMinor)

    /**
     * BR-ACC-029, BR-ACC-045, BR-PLN-013: [movement] is deleted: the installments that it paid are pending again, with what was
     * calculated for them, and the plans that it lowered are as they were before it.
     */
    suspend fun giveBack(movement: TransactionEntity) {
        db.plans().occurrencesOfTransaction(movement.id).forEach { db.plans().upsertOccurrence(it.copy(state = "pending", transactionId = null, effectiveRate = null)) }
        // What the bank charged in those it paid goes first: the rest of the plan is written with them.
        for (kept in PrepaidPlan.decode(movement.prepaidPlan).filter { it.billed }) {
            val calculated = kept.installments.associateBy { it.dueDate.toString() }
            for (occurrence in db.plans().occurrencesOf(kept.paymentId)) calculated[occurrence.dueDate]?.let { db.plans().upsertOccurrence(occurrence.with(it)) }
        }
        for (kept in PrepaidPlan.lowered(movement.prepaidPlan)) {
            // Those that were asked for come before the ones it lowered.
            val asked = of(kept.paymentId).filter { it.dueDate < kept.installments.first().dueDate }
            replace(kept.paymentId, kept.amountMinor, asked + kept.installments)
        }
    }

    companion object {
        fun installment(index: Int, occurrence: OccurrenceEntity) =
            Installment(index + 1, LocalDate.parse(occurrence.dueDate), occurrence.principalMinor ?: 0, occurrence.interestMinor ?: 0, occurrence.insuranceMinor)
    }
}
