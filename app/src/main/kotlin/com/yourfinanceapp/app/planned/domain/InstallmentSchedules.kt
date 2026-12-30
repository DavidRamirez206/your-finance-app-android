package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.ChargedAgain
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
        val start = Instant.ofEpochMilli(transaction.happenedAt).atZone(ZoneId.of(transaction.recordedZone)).toLocalDate()
        // BR-DBT-011: money borrowed from a bank loan is repaid in fixed installments over the loan's term.
        if (advance && card.type == AccountType.LOAN.code) {
            val rate = card.monthlyRate() ?: return
            write(planId, card, name(card, transaction), Amortization.fixedInstallment(transaction.amountMinor, card.termMonths ?: return, rate, start), PlanTerms(rate))
            return
        }
        if (!com.yourfinanceapp.rules.ledger.Transactions.hasPlan(transaction.installments, transaction.interestInOne)) return
        // DEC-173: a cash advance uses the card's cash advance rate when it has one.
        val terms = if (transaction.interestFree) PlanTerms(BigDecimal.ZERO) else card.charging.terms(card.monthlyRate(advance) ?: return, advance)
        write(planId, card, name(card, transaction), Amortization.card(transaction.amountMinor, transaction.installments, terms, start, card.cycle), terms)
    }

    /** The plans of the credit card [accountId] that have interest, which can be charged in another way (BR-ACC-037). */
    suspend fun chargeable(accountId: String): List<ChargeablePlan> {
        val origins = db.ledger().inInstallmentsOf(accountId).associateBy { PlanIds.forTransaction(it.id) }
        val replaced = db.ledger().replacedInstallmentsOf(accountId).mapNotNull { t -> PrepaidPlan.decode(t.prepaidPlan)?.let { t to it } }.groupBy { it.second.paymentId }
        return db.plans().paymentsOfAccount(accountId).mapNotNull { payment ->
            val origin = origins[payment.installmentPlanId] ?: return@mapNotNull null
            val terms = payment.terms?.takeIf { it.monthlyRate.signum() > 0 } ?: return@mapNotNull null
            val occurrences = db.plans().occurrencesOf(payment.id)
            ChargeablePlan(
                payment, terms, occurrences.filter { it.state == "pending" }.mapIndexed(PendingInstallments::installment),
                untouchedPurchase = origin.type == "expense" && occurrences.all { it.state == "pending" }, replaced = replaced[payment.id].orEmpty(),
            )
        }
    }

    /**
     * BR-ACC-037: those plans are charged as [charging] says, exactly as the server does: what is pending, and what a payment
     * ahead or a refund replaced, which returns charged in the same way.
     */
    suspend fun chargeAgain(accountId: String, charging: CardCharging) {
        for (plan in chargeable(accountId)) {
            if (plan.pending.isEmpty() && plan.replaced.isEmpty()) continue
            val now = plan.again(charging)
            if (now.terms == plan.terms) continue
            db.plans().upsertPayment(plan.payment.copy(planMethod = now.terms.method.code, planFirstInterestFree = now.terms.firstInterestFree))
            for ((movement, before) in plan.replaced) {
                val again = plan.again(charging, before.installments).installments
                db.ledger().updateTransactionRow(movement.copy(prepaidPlan = before.copy(amountMinor = again.first().amountMinor, installments = again).encode()))
            }
            if (plan.pending.isNotEmpty()) PendingInstallments(db).replace(plan.payment.id, now.installments.first().amountMinor, now.installments)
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
        remove(planId)
        val type = AccountType.fromCode(account.type)
        val debt = -account.initialBalanceMinor
        if (type != AccountType.LOAN && type != AccountType.MORTGAGE || debt <= 0) return
        val monthlyRate = account.monthlyRate() ?: return
        write(planId, account, PlanNames.of(account.name), Amortization.fixedInstallment(debt, account.termMonths ?: return, monthlyRate, since), PlanTerms(monthlyRate))
    }

    suspend fun removeForAccount(accountId: String) = remove(PlanIds.forAccount(accountId))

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
    suspend fun writeForDebt(planId: String, account: AccountEntity, bank: String, installments: List<Installment>, monthlyRate: BigDecimal) =
        write(planId, account, bank, installments, PlanTerms(monthlyRate))

    suspend fun removeForDebt(debt: com.yourfinanceapp.app.core.db.DebtEntity) = remove(PlanIds.forTransaction(debt.planOrigin))

    private suspend fun remove(planId: String) {
        val paymentId = PlanIds.payment(planId)
        db.plans().deleteOccurrencesOf(paymentId)
        db.plans().deletePayment(paymentId)
    }

    private suspend fun write(planId: String, account: AccountEntity, name: String, installments: List<Installment>, terms: PlanTerms) {
        val first = installments.first()
        val paymentId = PlanIds.payment(planId)
        db.plans().upsertPayment(
            PlannedPaymentEntity(
                id = paymentId, type = "expense", name = name, categoryId = db.ledger().categoryIdByKey(INTEREST_CATEGORY), accountId = account.id,
                amountMinor = first.amountMinor, currency = account.currency,
                paymentMethod = PaymentMethod.BANK_TRANSFER.code, paymentDate = first.dueDate.toString(), installmentPlanId = planId, nameAuto = true,
                planRate = terms.monthlyRate.toPlainString(), planMethod = terms.method.code, planFirstInterestFree = terms.firstInterestFree,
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

/** A plan of a credit card with interest: [pending] by date, and [replaced], the payments ahead and refunds that lowered it with what they replaced. */
class ChargeablePlan(
    val payment: PlannedPaymentEntity, val terms: PlanTerms, val pending: List<Installment>, private val untouchedPurchase: Boolean,
    val replaced: List<Pair<TransactionEntity, PrepaidPlan>> = emptyList(),
) {
    /** [installments] charged as [charging] says (BR-ACC-037). */
    fun again(charging: CardCharging, installments: List<Installment> = pending): ChargedAgain = charging.again(installments, terms, untouchedPurchase)
}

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

    /** The payment ahead was deleted: the installments it replaced come back as they were. */
    suspend fun restore(prepaid: PrepaidPlan) = replace(prepaid.paymentId, prepaid.amountMinor, prepaid.installments)

    companion object {
        fun installment(index: Int, occurrence: OccurrenceEntity) =
            Installment(index + 1, LocalDate.parse(occurrence.dueDate), occurrence.principalMinor ?: 0, occurrence.interestMinor ?: 0, occurrence.insuranceMinor)
    }
}
