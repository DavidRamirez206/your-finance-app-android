package com.yourfinanceapp.app.ui.planned

import com.yourfinanceapp.app.ui.transactions.keepOptionsFresh
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.app.ui.transactions.loadAccountOptions
import com.yourfinanceapp.app.ui.transactions.loadTransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.notification.NotificationType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

/** The notification settings of planned payments: the stored ones or the defaults of the type (BR-NOT-001, BR-NOT-005). */
private fun remindersOf(stored: List<NotificationPreferenceEntity>): NotificationPreferenceEntity {
    val defaults = NotificationUseCases.defaultsOf(NotificationType.PLANNED_PAYMENTS)
    return stored.firstOrNull { it.type == defaults.type }?.let { it.copy(reminderTime = it.reminderTime ?: defaults.reminderTime) } ?: defaults
}

private fun outcome(action: Action, r: RuleResult<*>) = Outcome(ActionMessages.of(action, r), r is RuleResult.Rejected, r is RuleResult.Ok)

/** A line of the planned payments list (FR-PLN-002). */
data class PlannedRow(val id: String, val name: String, val type: String, val amountMinor: Long, val currency: String, val icon: String?, val account: String?, val nextDue: LocalDate?, val recurring: Boolean, val installment: Boolean)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class PlannedListViewModel @Inject constructor(db: AppDatabase, private val plans: PlannedPaymentUseCases) : ViewModel() {
    val query = MutableStateFlow("")

    /** Any change to the planned payments or their occurrences lists again, with the current search. */
    val rows: StateFlow<List<PlannedRow>?> = combine(query, db.plans().observePayments(), db.plans().observeOccurrences()) { q, _, _ -> q }
        .debounce(60)
        .mapLatest { q ->
            plans.list(q).map { item ->
                val p = item.payment
                PlannedRow(p.id, p.name, p.type, item.amountMinor, p.currency, p.categoryId?.let { db.ledger().category(it) }?.icon, listOfNotNull(p.accountId, p.destinationAccountId).mapNotNull { db.ledger().account(it)?.name }.joinToString(" → ").ifEmpty { null },
                    item.nextDue, p.recUnit != null, p.installmentPlanId != null)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** UI-PLN: one planned payment, its category and account names, its tags and its pending occurrences. */
data class PlannedDetail(
    val payment: PlannedPaymentEntity, val category: String?, val icon: String?, val account: String?, val person: String?, val tags: List<String>, val pending: List<OccurrenceEntity>,
    /** The currency of its account, which an amount planned in another one is converted to (BR-PLN-010). */
    val accountCurrency: String = payment.currency,
    /** BR-ACC-016: the accounts an installment can be paid from, and the one that paid the same card or loan last. */
    val paying: List<AccountOption> = emptyList(),
    val lastPayer: String? = null,
    /** Today by the time its payments are recorded with, which says what is overdue (BR-ACC-029). */
    val today: LocalDate = LocalDate.now(),
    /** BR-PLN-018: the accounts this one can be charged to when it is confirmed; none for the handling fee of a card. */
    val chargeable: List<AccountOption> = emptyList(),
    /** BR-PLN-019: where a planned transfer goes. */
    val destination: AccountOption? = null,
    /** BR-TRX-028: the name of the debit card it is paid with. */
    val debitCard: String? = null,
    /** FR-ACC-042: its installments are of an enabled credit card, which can be paid whole. */
    val ofCard: Boolean = false,
    /** FR-ACC-039: what is left of its installments can be paid in others: it is of an enabled credit card, and its rate is on the device. */
    val otherInstallments: Boolean = false,
    /** DEC-311: the time of its reminders, its own or the one of its type. */
    val remindAt: LocalTime? = null,
)

/**
 * What confirming an occurrence records (FR-PLN-005): the amounts the user adjusted or the app converted, as
 * [PlannedPaymentUseCases.confirm] takes them, or the account that pays an installment and what leaves it.
 */
data class OccurrencePayment(
    val occurrenceId: String, val amountMinor: Long? = null, val plannedMinor: Long? = null,
    val payingAccountId: String? = null, val principalMinor: Long? = null, val interestMinor: Long? = null,
    /** BR-PLN-018: another account than the planned one, and how it is paid there. */
    val from: String? = null, val method: PaymentMethod? = null,
    /** BR-PLN-019: what reaches the destination of a transfer in another currency. */
    val arrivesMinor: Long? = null,
    /** BR-TRX-028: the debit card that pays. */
    val debitCardId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlannedDetailViewModel @Inject constructor(
    private val db: AppDatabase,
    private val plans: PlannedPaymentUseCases,
    private val names: DefaultCategoryNames,
) : ViewModel() {
    private val id = MutableStateFlow<String?>(null)
    fun watch(planId: String) { id.value = planId }

    /** Null while loading; [gone] once the planned payment no longer exists. */
    val detail: StateFlow<PlannedDetail?> = combine(id, db.plans().observePayments(), db.plans().observeOccurrences()) { planId, payments, occurrences ->
        val p = payments.firstOrNull { it.id == planId } ?: return@combine null
        Triple(p, occurrences.filter { it.plannedPaymentId == p.id && it.state == "pending" }, Unit)
    }.mapLatest { found ->
        val (p, pending) = found ?: return@mapLatest null.also { if (id.value != null) _gone.value = true }
        val category = p.categoryId?.let { db.ledger().category(it) }
        val tagNames = db.plans().tagsOf(p.id).mapNotNull { db.ledger().tag(it)?.name }
        val account = db.ledger().account(p.accountId)
        val ofCard = p.installmentPlanId != null && account?.type == AccountType.CREDIT_CARD.code && !account.disabled
        PlannedDetail(p, category?.let(names::nameOf), category?.icon, account?.name,
            p.counterpartyId?.let { db.counterparties().counterparty(it) }?.let { "${it.firstName} ${it.lastName}".trim() }, tagNames, pending,
            accountCurrency = account?.currency ?: p.currency, paying = if (p.installmentPlanId == null) emptyList() else paying(p, account),
            lastPayer = account?.takeIf { p.installmentPlanId != null && AccountType.fromCode(it.type).isDebt }?.let { db.ledger().lastPayer(it.id) }, today = plans.today(),
            chargeable = chargeable(p), destination = p.destinationAccountId?.let { id -> loadAccountOptions(db, disabled = true).firstOrNull { it.id == id } },
            debitCard = p.debitCardId?.let { db.cards().card(it) }?.name,
            ofCard = ofCard, otherInstallments = ofCard && p.planRate != null && pending.isNotEmpty(),
            remindAt = LocalTime.parse(p.remindAt?.takeIf { p.split == null } ?: remindersOf(db.notifications().preferences()).reminderTime))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    /**
     * BR-ACC-016: an installment is paid with money the user has, never with another debt. A bank loan has no account
     * of its own, so its installment is paid in its currency (BR-DBT-003).
     */
    private suspend fun paying(payment: PlannedPaymentEntity, account: AccountEntity?): List<AccountOption> {
        val bankLoan = account != null && !AccountType.fromCode(account.type).isDebt
        return loadAccountOptions(db).filter { !it.type.isDebt && (!bankLoan || it.currency == payment.currency) }
    }

    private suspend fun chargeable(payment: PlannedPaymentEntity): List<AccountOption> {
        if (payment.installmentPlanId != null || payment.cardId != null || payment.split != null) return emptyList()
        val type = TransactionType.fromCode(payment.type)
        return loadAccountOptions(db).filter {
            if (type == TransactionType.TRANSFER) !it.type.isDebt && it.id != payment.destinationAccountId else Transactions.accepts(it.type, type)
        }
    }

    fun confirm(payment: OccurrencePayment, done: (Outcome) -> Unit) = viewModelScope.launch {
        val paying = payment.payingAccountId
        done(outcome(Action.PLANNED_CONFIRMED,
            if (paying == null) plans.confirm(payment.occurrenceId, payment.amountMinor, payment.plannedMinor, payment.from, payment.method, payment.arrivesMinor, payment.debitCardId)
            else plans.payInstallment(payment.occurrenceId, paying, payment.principalMinor, payment.interestMinor)))
    }

    fun prepay(paymentId: String, request: PrepayRequest, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(outcome(Action.INSTALLMENTS_PREPAID, plans.prepay(paymentId, request.payingAccountId, request.amountMinor, request.mode, request.paidMinor)))
    }

    fun skip(occurrenceId: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.PLANNED_SKIPPED, plans.skip(occurrenceId))) }

    fun delete(planId: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.PLANNED_DELETED, plans.delete(planId))) }
}

@HiltViewModel
class EditPlannedViewModel @Inject constructor(
    private val db: AppDatabase,
    private val plans: PlannedPaymentUseCases,
    private val names: DefaultCategoryNames,
    private val categories: CategoryUseCases,
) : ViewModel() {
    private val _options = MutableStateFlow(TransactionOptions())
    val options: StateFlow<TransactionOptions> = _options.asStateFlow()
    init {
        viewModelScope.launch {
            _options.value = runCatching { loadTransactionOptions(db, names, categories) }.getOrDefault(TransactionOptions())
            viewModelScope.keepOptionsFresh(db, _options) { loadTransactionOptions(db, names, categories) }
        }
    }

    /** FR-NOT-003: whether planned payments remind, and the time of those without one of their own. */
    val reminding: StateFlow<NotificationPreferenceEntity> = db.notifications().observePreferences().map(::remindersOf)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), remindersOf(emptyList()))

    /** The planned payment as it is stored, or the first account for a new one. */
    suspend fun fill(form: PlannedForm, planId: String?) {
        if (planId != null) db.plans().payment(planId)?.let { form.fill(it, db.plans().tagsOf(it.id)) }
        else loadTransactionOptions(db, names, categories).accounts.firstOrNull()?.let { form.accountId = it.id }
    }

    /** The members of the joint account the expense is charged to, the owner first by date (FR-PLN-009). */
    suspend fun members(accountId: String?): List<PlanPerson> = com.yourfinanceapp.app.core.guardedSuspend("planned.members", emptyList()) {
        accountId?.let { db.sharing().members("account", it) }.orEmpty().map { PlanPerson(it.userId, "${it.firstName} ${it.lastName}".trim()) }
    }

    private fun action(editing: Boolean) = if (editing) Action.PLANNED_UPDATED else Action.PLANNED_CREATED

    fun check(input: PlannedPaymentInput, editing: Boolean, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = db.dryRun { if (editing) plans.update(input) else plans.create(input) }
        done(if (r is RuleResult.Rejected) outcome(action(editing), r) else null)
    }

    fun save(input: PlannedPaymentInput, editing: Boolean, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(outcome(action(editing), if (editing) plans.update(input) else plans.create(input)))
    }
}
