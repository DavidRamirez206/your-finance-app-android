package com.yourfinanceapp.app.ui.accounts

import com.yourfinanceapp.app.ui.components.AmountField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.accounts.domain.CardFollow
import com.yourfinanceapp.app.accounts.domain.CardPartInput
import com.yourfinanceapp.app.accounts.domain.Deferrable
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ColorPicker
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.notifications.NotifyOff
import com.yourfinanceapp.app.ui.notifications.canNotify
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardCycle
import com.yourfinanceapp.rules.account.CardInstallments
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.CardTerms
import com.yourfinanceapp.rules.account.ChargedPlan
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.interest.Rates
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.rules.money.NumberFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import javax.inject.Inject
import com.yourfinanceapp.rules.notification.AlertKind
import com.yourfinanceapp.rules.notification.BalanceAlerts
import com.yourfinanceapp.rules.notification.NotificationType

/** The account as the user fills it (UI-ACC-002); amounts are typed in the user's number format. */
class AccountForm(private val format: NumberFormat) {
    var id by mutableStateOf<String?>(null)
    var name by mutableStateOf("")
    var description by mutableStateOf("")
    private var chosenType by mutableStateOf<AccountType?>(null)

    /** DEC-259: no type comes chosen, since what the account is for depends on it. */
    val typeMissing: Boolean get() = chosenType == null
    var type: AccountType
        get() = chosenType ?: AccountType.GENERAL
        set(value) { chosenType = value }
    var currency by mutableStateOf("")
    var color by mutableStateOf("#2e7d32")
    /** As it is typed, always without a sign: on an account of debt it is what is owed, kept as a negative balance (BR-ACC-003). */
    var initial by mutableStateOf("")
    var creditLimit by mutableStateOf("")
    var rate by mutableStateOf("")
    /** DEC-173: a credit card asks the rate of its cash advances. */
    var advanceRate by mutableStateOf("")
    private var advanceAsked by mutableStateOf(false)

    /** DEC-230: whether its cash advances have a rate of their own; without it they use the interest rate. */
    var otherAdvanceRate: Boolean
        get() = advanceAsked || advanceRate.isNotEmpty()
        set(value) { advanceAsked = value; if (!value) advanceRate = "" }
    /** BR-ACC-034: the days a credit card is cut and paid on. */
    var cutoffDay by mutableStateOf<Int?>(null)
    var paymentDay by mutableStateOf<Int?>(null)
    var rateType by mutableStateOf<RateType?>(null)
    /** FR-ACC-038: how the debt that a new credit card comes with is paid: what was paid the last time, or [severalDebts], said one by one later. */
    var lastPaid by mutableStateOf("")
    var monthPaid by mutableStateOf(false)
    var severalDebts by mutableStateOf(false)
    var term by mutableStateOf("")
    var minAlert by mutableStateOf(false)
    var minThreshold by mutableStateOf("")
    var maxAlert by mutableStateOf(false)
    var maxThreshold by mutableStateOf("")
    /** DEC-293: a loan or a mortgage has no alert, and a credit card only the minimum one. */
    val hasMinAlert: Boolean get() = BalanceAlerts.offered(AlertKind.MINIMUM, type)
    val hasMaxAlert: Boolean get() = BalanceAlerts.offered(AlertKind.MAXIMUM, type)
    var excluded by mutableStateOf(false)

    /** DEC-247: the debit card a new savings or checking account is created with, and its name. */
    var hasDebitCard by mutableStateOf(false)
    var debitCard by mutableStateOf("")

    /** FR-ACC-025: the handling fee of the card created here, of debit or of credit. */
    val fee = FeeForm(format)

    /** DEC-247: the account a credit card is paid from; null when it has none. */
    var paidFrom by mutableStateOf<String?>(null)
    val newDebitCard: Boolean get() = id == null && hasDebitCard && type.acceptsDebitCard

    /** What the account brings with it besides itself; [feeName] is how its fee is called. */
    fun cards(feeName: String, today: java.time.LocalDate = java.time.LocalDate.now()): RuleResult<AccountCards> {
        val credit = type == AccountType.CREDIT_CARD
        val charged = if (id == null && (credit || newDebitCard)) when (val r = fee.input(feeName)) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r } else null
        val owed = debt(today)
        val left = owed?.let(::installmentsLeft)
        if (left is RuleResult.Rejected && !left.paidWhole) return left
        return RuleResult.ok(AccountCards(debitCard.takeIf { newDebitCard }, paidFrom.takeIf { credit }, charged, if (left is RuleResult.Ok) part(owed) else null))
    }

    /** Whether a new credit card comes owing something, so it can be asked how that is paid (UI-ACC-009). */
    val owesAlready: Boolean get() = id == null && type == AccountType.CREDIT_CARD && (owedMinor() ?: 0) > 0

    private fun owedMinor(): Long? = format.parse(initial)?.takeIf { it.scale() <= Money.DECIMALS }?.let(Money::toMinor)

    /** What a new credit card already owes, as it can be put in installments; null until its rate is known. */
    fun debt(today: java.time.LocalDate): Deferrable? {
        if (!owesAlready) return null
        val monthly = rateType?.let { t -> com.yourfinanceapp.app.ui.components.RateInput.value(rate, format)?.takeIf(Rates::isPercent)?.let { Rates.monthly(it, t) } } ?: return null
        val cycle = CardCycle.of(cutoffDay, paymentDay)
        return Deferrable(currency, CardTerms(CardCharging(), monthly, cycle = cycle), CardBook(-owedMinor()!!, cycle = cycle, today = today, cycleSince = today), owedMinor()!!)
    }

    private fun part(debt: Deferrable): CardPart = CardPart(debt.owedMinor, paidMinor = com.yourfinanceapp.app.ui.debts.parseMinor(format, lastPaid)).let { it.copy(monthPaid = monthPaid && debt.closedPayment(it) != null) }

    /** BR-ACC-040: the installments that the last payment says are left of [debt]; null while it is not said. */
    fun installmentsLeft(debt: Deferrable): RuleResult<ChargedPlan>? = part(debt).takeIf { !severalDebts && (it.paidMinor ?: 0) > 0 }?.let(debt::plan)

    /** FR-ACC-038 A2: the date of the payment that may have been made already. */
    fun closedPayment(debt: Deferrable): java.time.LocalDate? = debt.closedPayment(part(debt))

    /** Currency, type and initial balance cannot change once the account has transactions (BR-ACC-008). */
    var locked by mutableStateOf(false)

    /** DEC-177: a linked goal locks the type and the initial balance (not the currency). */
    var goalLinked by mutableStateOf(false)

    /** DEC-310: the type the account has, which it can keep even when new accounts are not offered it. */
    private var storedType by mutableStateOf<AccountType?>(null)
    val types: List<AccountType> get() = AccountType.entries.filter { if (typeLocked) it == type else it.offered || it == storedType }

    /** DEC-177: whether the account is disabled now. */
    var disabled by mutableStateOf(false)
    val typeLocked: Boolean get() = locked || goalLinked

    val isDebt: Boolean get() = type.isDebt
    val hasCreditLimit: Boolean get() = type == AccountType.CREDIT_CARD
    val hasRate: Boolean get() = type == AccountType.CREDIT_CARD || type == AccountType.LOAN || type == AccountType.MORTGAGE
    val hasTerm: Boolean get() = type == AccountType.LOAN || type == AccountType.MORTGAGE

    /** BR-ACC-003: said while typing, since the credit limit is asked further down. */
    val debtOverLimit: Boolean get() {
        if (!hasCreditLimit || typeLocked) return false
        return (format.parse(initial) ?: return false) > (format.parse(creditLimit) ?: return false)
    }

    fun fill(account: AccountEntity, locked: Boolean) {
        id = account.id; name = account.name; description = account.description; type = AccountType.fromCode(account.type); storedType = type
        currency = account.currency; color = account.color; initial = text(kotlin.math.abs(account.initialBalanceMinor))
        creditLimit = account.creditLimitMinor?.let(::text).orEmpty(); rate = stored(account.interestRate); advanceRate = stored(account.cashAdvanceRate)
        cutoffDay = account.cutoffDay; paymentDay = account.paymentDay
        rateType = account.rateType?.let { code -> RateType.entries.firstOrNull { it.code == code } }; term = account.termMonths?.toString().orEmpty()
        minAlert = account.minAlertEnabled; minThreshold = account.minAlertThresholdMinor?.let(::text).orEmpty()
        maxAlert = account.maxAlertEnabled; maxThreshold = account.maxAlertThresholdMinor?.let(::text).orEmpty()
        excluded = account.excludedFromStatistics; this.locked = locked; disabled = account.disabled
    }

    private fun stored(rate: String?): String = rate?.toBigDecimalOrNull()?.let { com.yourfinanceapp.app.ui.components.RateInput.text(it, format) }.orEmpty()

    private fun text(minor: Long): String = format.format(minor).replace(format.thousands.toString(), "")

    private fun amount(text: String, ruleId: String, reason: String): RuleResult<Long?> {
        if (text.isBlank()) return RuleResult.ok(null)
        val value = format.parse(text) ?: return RuleResult.rejected(ruleId, reason)
        if (value.scale() > Money.DECIMALS) return RuleResult.rejected(ruleId, reason)
        return RuleResult.ok(Money.toMinor(value))
    }

    /** The input, or the first value typed here that is not a number; every rule is checked by the use case. */
    fun input(): RuleResult<AccountInput> {
        if (typeMissing) return RuleResult.rejected("FR-ACC-002", "choose_type")
        val initialMinor = when (val r = amount(initial, "BR-ACC-003", if (isDebt) "the initial debt must be between 0 and 999,999,999.99" else "initial balance must be between 0 and 999,999,999.99")) { is RuleResult.Ok -> r.value ?: 0; is RuleResult.Rejected -> return r }
        val limit = if (hasCreditLimit) when (val r = amount(creditLimit, "BR-ACC-010", "credit limit must be between 0.01 and 999,999,999.99")) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r } else null
        val minOn = hasMinAlert && minAlert
        val maxOn = hasMaxAlert && maxAlert
        // The amount of an alert that is off is not on the screen: it cannot stop the account from being saved.
        val min = if (!minOn) null else when (val r = amount(minThreshold, "BR-ACC-007", "threshold must be between 0.01 and 999,999,999.99")) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        val max = if (!maxOn) null else when (val r = amount(maxThreshold, "BR-ACC-007", "threshold must be between 0.01 and 999,999,999.99")) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        val rateValue: BigDecimal? = if (hasRate && rate.isNotBlank()) com.yourfinanceapp.app.ui.components.RateInput.value(rate, format) ?: return RuleResult.rejected("BR-ACC-010", "interest rate must be between 0 and 100 with four decimals") else null
        val card = type == AccountType.CREDIT_CARD
        // DEC-230: left out, the advances use the card's interest rate.
        val advanceValue: BigDecimal? = if (card && advanceRate.isNotBlank()) com.yourfinanceapp.app.ui.components.RateInput.value(advanceRate, format) ?: return RuleResult.rejected("BR-ACC-010", "cash advance rate must be between 1 and 100 with four decimals") else null
        val termValue = if (hasTerm && term.isNotBlank()) term.toIntOrNull() ?: return RuleResult.rejected("BR-ACC-011", "term must be between 1 and 480 months") else null
        return RuleResult.ok(
            AccountInput(
                id = id ?: java.util.UUID.randomUUID().toString(),
                name = name, description = description, type = type, currency = currency, color = color,
                initialBalanceMinor = if (isDebt) -initialMinor else initialMinor, excludedFromStatistics = excluded,
                minAlertEnabled = minOn, minAlertThresholdMinor = min,
                maxAlertEnabled = maxOn, maxAlertThresholdMinor = max,
                creditLimitMinor = limit, interestRate = rateValue, rateType = if (hasRate) rateType else null, termMonths = termValue, cashAdvanceRate = advanceValue,
                cutoffDay = cutoffDay.takeIf { card }, paymentDay = paymentDay.takeIf { card },
            ),
        )
    }
}

/** AC-ACC-038-07: the next payment pays all of it, so it has no installments; that stops nobody from saving the card. */
private val RuleResult.Rejected.paidWhole: Boolean get() = violation.ruleId == CardInstallments.DEDUCED && violation.detail == "one_payment"

/** FR-ACC-038, UI-ACC-009: how the debt a new credit card comes with is paid. It can be left empty and said another day. */
@Composable
private fun AlreadyOwed(form: AccountForm, today: java.time.LocalDate) = Column(Modifier.fillMaxWidth().testTag("acc-already-owed"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
    val debt = form.debt(today)
    val left = debt?.let(form::installmentsLeft)
    if (!form.severalDebts) {
        val refused = (left as? RuleResult.Rejected)?.takeUnless { it.paidWhole }
        AmountField(form.lastPaid, { form.lastPaid = it }, stringResource(R.string.acc_last_paid), Modifier.fillMaxWidth().testTag("acc-last-paid"),
            hint = stringResource(if (left is RuleResult.Rejected) R.string.acc_last_paid_whole else R.string.acc_last_paid_hint),
            error = refused?.let { stringResource(UserMessages.refusal(it.violation.ruleId, it.violation.detail)) })
        if (left is RuleResult.Ok) {
            val plan = left.value
            Text(pluralStringResource(R.plurals.acc_installments_left, plan.installments.size, plan.installments.size), Modifier.testTag("acc-installments-left"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            com.yourfinanceapp.app.ui.transactions.PlanLines(plan.installments, plan.terms, form.currency)
            form.closedPayment(debt)?.let { date ->
                SwitchRow(stringResource(R.string.def_month_paid, com.yourfinanceapp.app.ui.home.longDate(date.toString())), form.monthPaid, { form.monthPaid = it }, Modifier.testTag("acc-month-paid"), description = stringResource(R.string.def_month_paid_hint))
            }
        }
    }
    SwitchRow(stringResource(R.string.acc_several), form.severalDebts, { form.severalDebts = it }, Modifier.testTag("acc-several"), description = stringResource(R.string.acc_several_hint))
}

/** A date with this [day] of the month to open the calendar on, from [today]'s month on: not every month has a 31. */
internal fun dateWithDay(day: Int, today: java.time.LocalDate): java.time.LocalDate =
    generateSequence(java.time.YearMonth.from(today)) { it.plusMonths(1) }.first { it.lengthOfMonth() >= day }.atDay(day)

/**
 * BR-ACC-034, DEC-276: the days of the statement, touched on a calendar and never typed. Both are needed, so after
 * the first cut-off day the calendar of the payment day opens by itself.
 */
@Composable
private fun CardDays(form: AccountForm) {
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    @Composable
    fun day(value: Int?, label: Int, hint: Int, which: String) = Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        SecondaryButton(
            "${stringResource(label)}: ${value?.let { stringResource(R.string.acc_day_each_month, it) } ?: stringResource(R.string.entry_choose)}",
            { choosing = which }, Modifier.fillMaxWidth().testTag("acc-$which-day"), icon = "act_calendar",
        )
        Hint(hint)
    }
    day(form.cutoffDay, R.string.acc_cutoff_day, R.string.acc_cutoff_day_hint, "cutoff")
    day(form.paymentDay, R.string.acc_payment_day, R.string.acc_payment_day_hint, "payment")
    if (form.cutoffDay != null || form.paymentDay != null) {
        com.yourfinanceapp.app.ui.components.QuietButton(stringResource(R.string.acc_days_remove), { form.cutoffDay = null; form.paymentDay = null }, Modifier.testTag("acc-days-none"))
    }
    choosing?.let { which ->
        val cutoff = which == "cutoff"
        // Another calendar for each day: the second one does not keep what was touched in the first.
        androidx.compose.runtime.key(which) {
            com.yourfinanceapp.app.ui.components.DayDialog(
                (if (cutoff) form.cutoffDay else form.paymentDay)?.let { dateWithDay(it, java.time.LocalDate.now()) },
                onPick = { picked ->
                    if (cutoff) form.cutoffDay = picked.dayOfMonth else form.paymentDay = picked.dayOfMonth
                    choosing = if (cutoff && form.paymentDay == null) "payment" else null
                },
                onDismiss = { choosing = null }, title = stringResource(if (cutoff) R.string.acc_cutoff_day else R.string.acc_payment_day),
            )
        }
    }
}

/** The cards an account is saved with: a new [debit] one by its name, the account a credit card is [paidFrom], the [fee] of the new card, and the installments of what it already owes, [debt]. */
data class AccountCards(val debit: String? = null, val paidFrom: String? = null, val fee: com.yourfinanceapp.app.cards.domain.FeeInput? = null, val debt: CardPart? = null)

/** What is about to be saved, and what follows it of a credit card (FR-ACC-041). */
private class Saving(val input: AccountInput, val with: AccountCards, val follow: CardFollow?)

data class AccountSaved(val text: Int, val error: Boolean, val done: Boolean, val values: List<String> = emptyList())

@HiltViewModel
class EditAccountViewModel @Inject constructor(
    private val db: AppDatabase, private val accounts: AccountUseCases, private val cards: com.yourfinanceapp.app.cards.domain.CardUseCases, private val debts: CardDebtUseCases,
) : ViewModel() {
    /** The day the account would be recorded on now, which the installments of its debt count from. */
    val today: StateFlow<java.time.LocalDate> = kotlinx.coroutines.flow.flow { emit(debts.today()) }.stateIn(viewModelScope, SharingStarted.Eagerly, java.time.LocalDate.now())

    /** FR-CUR-002: every currency, the user's first; one not added yet is added when chosen. */
    val currencies: StateFlow<List<com.yourfinanceapp.app.core.db.CurrencyEntity>> = db.currencies().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** BR-ACC-027: the savings, checking and general accounts, the ones a card can have. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val forCards: StateFlow<List<com.yourfinanceapp.app.ui.transactions.AccountOption>> = db.ledger().observeAccounts()
        .mapLatest { com.yourfinanceapp.app.ui.transactions.loadAccountOptions(db).filter { it.type.acceptsDebitCard } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The account as it is stored, or the local currency for a new one. */
    suspend fun fill(form: AccountForm, accountId: String?) {
        if (accountId != null) db.ledger().account(accountId)?.let { form.fill(it, db.ledger().entryCount(it.id) > 0); form.goalLinked = db.ledger().goalLinks(it.id) > 0; form.paidFrom = db.cards().card(it.id)?.accountId }
        else db.currencies().local()?.let { form.currency = it.code }
    }

    private fun action(editing: Boolean) = if (editing) Action.ACCOUNT_UPDATED else Action.ACCOUNT_CREATED

    /** The account and its cards, all or nothing. */
    private suspend fun write(input: AccountInput, with: AccountCards, editing: Boolean, pendingToo: Boolean = false): RuleResult<String> {
        val saved = if (editing) accounts.update(input, pendingToo) else accounts.create(input)
        if (saved is RuleResult.Rejected) return saved
        if (with.debit != null) return cards.createDebit(with.debit, input.id, with.fee)
        if (input.type != AccountType.CREDIT_CARD) return saved
        if (with.debt != null) debts.put(CardPartInput(input.id, with.debt)).let { if (it is RuleResult.Rejected) return it }
        if (with.paidFrom != db.cards().card(input.id)?.accountId) cards.update(input.id, "", with.paidFrom).let { if (it is RuleResult.Rejected) return it }
        return if (with.fee != null) cards.setFee(input.id, with.fee) else saved
    }

    /** Why it cannot be saved or, when it can, what a credit card has in installments that follows the change (FR-ACC-041). */
    fun check(input: AccountInput, with: AccountCards, editing: Boolean, onResult: (AccountSaved?, CardFollow?) -> Unit) = viewModelScope.launch {
        val r = db.dryRun { write(input, with, editing) }
        if (r is RuleResult.Rejected) onResult(AccountSaved(ActionMessages.of(action(editing), r), true, false), null)
        else onResult(null, if (editing) accounts.following(input) else null)
    }

    /** [pendingToo]: the new rate of a credit card is also for what it already owes (BR-ACC-015). */
    fun save(input: AccountInput, with: AccountCards, editing: Boolean, pendingToo: Boolean, onResult: (AccountSaved) -> Unit) = viewModelScope.launch {
        val r = write(input, with, editing, pendingToo)
        onResult(AccountSaved(ActionMessages.of(action(editing), r), r is RuleResult.Rejected, r is RuleResult.Ok))
    }

    /** BR-ACC-009: an account in use is refused before asking, naming what uses it; null when it can be deleted. */
    fun checkDelete(id: String, onResult: (AccountSaved?) -> Unit) = viewModelScope.launch {
        val refused = if (db.ledger().entryCount(id) > 0) R.string.msg_c_account_has_transactions to emptyList() else db.ledger().accountUser(id)?.let { USED_BY.getValue(it.kind) to listOf(it.name) }
        onResult(refused?.let { (text, values) -> AccountSaved(text, true, false, values) })
    }

    fun delete(id: String, onResult: (AccountSaved) -> Unit) = viewModelScope.launch {
        val r = accounts.delete(id)
        onResult(AccountSaved(ActionMessages.of(Action.ACCOUNT_DELETED, r), r is RuleResult.Rejected, r is RuleResult.Ok))
    }

    private companion object {
        val USED_BY = mapOf(
            "goal" to R.string.cur_used_by_goal, "budget" to R.string.cur_used_by_budget, "planned_payment" to R.string.cur_used_by_planned, "debt" to R.string.acc_used_by_debt,
        )
    }

    /** DEC-177, DEC-194: disables or enables the account. */
    fun setDisabled(id: String, disable: Boolean, onResult: (AccountSaved) -> Unit) = viewModelScope.launch {
        val r = if (disable) accounts.disable(id) else accounts.enable(id)
        val text = when {
            r is RuleResult.Rejected && r.violation.ruleId == "BR-ACC-026" -> R.string.acc_disable_balance
            r is RuleResult.Rejected -> com.yourfinanceapp.app.core.UserMessages.refusal(r.violation.ruleId, r.violation.detail)
            disable -> R.string.acc_disabled_done
            else -> R.string.acc_enabled_done
        }
        onResult(AccountSaved(text, r is RuleResult.Rejected, r is RuleResult.Ok))
    }
}

/** UI-ACC-002: main, notifications and actions, each item with a short description of what it is. */
@Composable
fun EditAccountScreen(
    form: AccountForm, currencies: List<com.yourfinanceapp.app.core.db.CurrencyEntity>, onSave: () -> Unit, onDelete: (() -> Unit)?,
    onToggleDisabled: (() -> Unit)? = null,
    onAddCurrency: (String, (Boolean) -> Unit) -> (() -> Unit) = { _, done -> done(false); {} },
    onDebitCard: (() -> Unit)? = null, payers: List<com.yourfinanceapp.app.ui.transactions.AccountOption> = emptyList(), today: java.time.LocalDate = java.time.LocalDate.now(),
) {
    var choosingCurrency by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("edit-account"),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Section(R.string.acc_section_main) {
            AppTextField(form.name, { form.name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("acc-name"), hint = stringResource(R.string.acc_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
            AppTextField(form.description, { form.description = it }, stringResource(R.string.acc_description), Modifier.fillMaxWidth().testTag("acc-description"), text = com.yourfinanceapp.app.ui.components.TextSpec.note(),
                singleLine = false, hint = stringResource(R.string.acc_description_hint))
            // DEC-195: while disabled only the name and the description change.
            if (form.disabled) Hint(R.string.acc_disabled_edit_hint)
            if (!form.disabled) {
            Text(stringResource(R.string.acc_type), style = MaterialTheme.typography.labelLarge)
            if (form.typeLocked) Hint(if (form.locked) R.string.acc_locked_hint else R.string.acc_goal_locked_hint)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                // BR-ACC-008: with transactions only the account's own type is shown, and it cannot change.
                // DEC-172: loans and mortgages are debts with a bank now; an existing account keeps its own type.
                // DEC-310: nor bonus, insurance and investment, whose value would have to be kept up to date by hand.
                form.types.forEach { t ->
                    AppChip(stringResource(Labels.accountType(t)), !form.typeMissing && t == form.type, { if (!form.typeLocked) form.type = t }, Modifier.testTag("acc-type-${t.code}"))
                }
                // DEC-235: a debit card is not an account; it asks which one it takes the money from.
                if (onDebitCard != null) AppChip(stringResource(R.string.method_debit_card), false, onDebitCard, Modifier.testTag("acc-type-debit_card"))
            }
            Text(stringResource(if (form.typeMissing) R.string.acc_type_choose else Labels.accountTypeMeaning(form.type)), Modifier.testTag("acc-type-meaning"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(
                "${stringResource(R.string.acc_currency)}: ${form.currency.ifEmpty { stringResource(R.string.entry_choose) }}",
                { if (!form.locked) choosingCurrency = true }, Modifier.fillMaxWidth().testTag("acc-currency"), icon = "act_currency", enabled = !form.locked,
            )
            AmountField(form.initial, { form.initial = it }, stringResource(if (form.isDebt) R.string.acc_initial_debt else R.string.acc_initial_balance), Modifier.fillMaxWidth().testTag("acc-initial"), hint = stringResource(if (form.locked) R.string.acc_locked_hint else if (form.goalLinked) R.string.acc_goal_locked_hint else if (form.isDebt) R.string.acc_initial_debt_hint else R.string.acc_initial_hint), enabled = !form.typeLocked,
                error = if (form.debtOverLimit) stringResource(R.string.msg_c_initial_debt_limit) else null)
            Text(stringResource(R.string.acc_color), style = MaterialTheme.typography.labelLarge)
            ColorPicker(form.color, { form.color = it }, form.name.ifBlank { stringResource(R.string.acc_name) })
            }
        }
        if (!form.disabled && (form.hasCreditLimit || form.hasRate)) {
            Section(R.string.acc_section_credit) {
                if (form.hasCreditLimit) AmountField(form.creditLimit, { form.creditLimit = it }, stringResource(R.string.acc_credit_limit), Modifier.fillMaxWidth().testTag("acc-limit"))
                // DEC-275: first how the bank gives the rate; the rest is asked when it is known.
                com.yourfinanceapp.app.ui.components.RateFields(form.rateType, { form.rateType = it }, form.rate, { form.rate = it }, stringResource(R.string.acc_rate), stringResource(R.string.acc_rate_hint), "acc-rate")
                // DEC-230: most cards charge the same for cash advances, so another rate is asked only when there is one.
                if (form.type == AccountType.CREDIT_CARD && form.rateType != null) {
                    SwitchRow(stringResource(R.string.acc_advance_other), form.otherAdvanceRate, { form.otherAdvanceRate = it }, Modifier.testTag("acc-advance-other"), description = stringResource(R.string.acc_advance_other_hint))
                    if (form.otherAdvanceRate) com.yourfinanceapp.app.ui.components.RateField(form.advanceRate, { form.advanceRate = it }, form.rateType, stringResource(R.string.acc_advance_rate), stringResource(R.string.acc_advance_rate_hint), "acc-advance-rate", BigDecimal.ONE)
                }
                // BR-ACC-034: with its days, its installments and what is to be paid follow the statements of the bank.
                if (form.type == AccountType.CREDIT_CARD) CardDays(form)
                // After its rate and its days, which its installments are calculated with.
                if (form.owesAlready) AlreadyOwed(form, today)
                if (form.hasTerm) AppTextField(form.term, { form.term = it.filter(Char::isDigit).take(3) }, stringResource(R.string.acc_term), Modifier.fillMaxWidth().testTag("acc-term"), keyboard = KeyboardType.Number, text = com.yourfinanceapp.app.ui.components.TextSpec.number(3, 1..480))
            }
        }
        if (form.id == null && form.type.acceptsDebitCard) Section(R.string.method_debit_card) {
            SwitchRow(stringResource(R.string.acc_debit_has), form.hasDebitCard, { form.hasDebitCard = it }, Modifier.testTag("acc-debit"), description = stringResource(R.string.acc_debit_has_hint))
            if (form.hasDebitCard) DebitCardName(form.debitCard, { form.debitCard = it }, "acc-debit-name")
            if (form.hasDebitCard) FeeFields(form.fee, form.currency.ifEmpty { null })
        }
        if (!form.disabled && form.type == AccountType.CREDIT_CARD) Section(R.string.card_section_credit) {
            if (payers.isNotEmpty()) {
                Text(stringResource(R.string.card_paid_from), style = MaterialTheme.typography.labelLarge)
                Hint(R.string.card_paid_from_hint)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.card_paid_from_none), form.paidFrom == null, { form.paidFrom = null }, Modifier.testTag("acc-paid-none"))
                    payers.forEach { a -> AppChip(a.name, form.paidFrom == a.id, { form.paidFrom = a.id }, Modifier.testTag("acc-paid-${a.id}")) }
                }
            }
            if (form.id == null) FeeFields(form.fee, form.currency.ifEmpty { null })
        }
        if (!form.disabled && form.hasMinAlert) Section(R.string.acc_section_notifications) {
            // FR-NOT-008: an alert nobody would see cannot be set.
            val can = canNotify(NotificationType.ACCOUNTS)
            NotifyOff(NotificationType.ACCOUNTS)
            SwitchRow(stringResource(R.string.acc_min_alert), form.minAlert, { form.minAlert = it }, Modifier.testTag("acc-min-alert"),
                // BR-ACC-006: the one of a card watches the credit left, not its balance.
                description = stringResource(if (form.type == AccountType.CREDIT_CARD) R.string.acc_min_alert_card_hint else R.string.acc_min_alert_hint), enabled = can)
            if (form.minAlert) AmountField(form.minThreshold, { form.minThreshold = it }, stringResource(R.string.acc_threshold), Modifier.fillMaxWidth().testTag("acc-min-threshold"), enabled = can)
            if (form.hasMaxAlert) SwitchRow(stringResource(R.string.acc_max_alert), form.maxAlert, { form.maxAlert = it }, Modifier.testTag("acc-max-alert"), description = stringResource(R.string.acc_max_alert_hint), enabled = can)
            if (form.hasMaxAlert && form.maxAlert) AmountField(form.maxThreshold, { form.maxThreshold = it }, stringResource(R.string.acc_threshold), Modifier.fillMaxWidth().testTag("acc-max-threshold"), enabled = can)
        }
        if (!form.disabled) Section(R.string.acc_section_actions) {
            SwitchRow(stringResource(R.string.acc_excluded), form.excluded, { form.excluded = it }, Modifier.testTag("acc-excluded"), description = stringResource(R.string.acc_excluded_hint))
        }
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("acc-save"), icon = "act_save")
        // DEC-177: a disabled account keeps its history and can be enabled again.
        if (onToggleDisabled != null) {
            SecondaryButton(stringResource(if (form.disabled) R.string.acc_enable else R.string.acc_disable), onToggleDisabled, Modifier.fillMaxWidth().testTag("acc-disable"), icon = if (form.disabled) "act_add" else "act_close")
            Hint(if (form.disabled) R.string.acc_enable_hint else R.string.acc_disable_hint)
        }
        if (onDelete != null) SecondaryButton(stringResource(R.string.acc_delete), onDelete, Modifier.fillMaxWidth().testTag("acc-delete"), icon = "act_delete")
        Spacer(Modifier.navigationBarsPadding())
    }
    if (choosingCurrency) {
        com.yourfinanceapp.app.ui.components.CurrencySheet(currencies, form.currency, onPick = { form.currency = it; choosingCurrency = false }, onAdd = onAddCurrency, onDismiss = { choosingCurrency = false })
    }
}

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    AppCard(Modifier.fillMaxWidth()) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun Hint(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** New or edited account: check without writing, confirm (SRC L60), save, tell, go back. A new one can come with its [type] chosen. */
@Composable
fun EditAccountRoute(accountId: String?, type: String? = null, model: EditAccountViewModel = viewModel()) {
    val display = LocalDisplay.current
    val form = com.yourfinanceapp.app.ui.common.rememberForm(display.format) { AccountForm(display.format).also { f -> type?.let { f.type = AccountType.fromCode(it) } } }
    com.yourfinanceapp.app.ui.common.FillOnce(accountId) { model.fill(form, accountId) }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    val currencies by model.currencies.collectAsState()
    val picker: com.yourfinanceapp.app.ui.components.CurrencyPickerViewModel = viewModel()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var confirming by remember { mutableStateOf<Saving?>(null) }
    val forCards by model.forCards.collectAsState()
    val feeName = stringResource(R.string.card_fee_name, if (form.newDebitCard) form.debitCard.trim() else form.name.trim())
    var deleting by rememberSaveable { mutableStateOf(false) }
    var toggling by rememberSaveable { mutableStateOf(false) }
    var debitCard by rememberSaveable { mutableStateOf(false) }
    val editing = accountId != null
    val today by model.today.collectAsState()
    EditAccountScreen(
        form, currencies,
        onSave = {
            when (val input = form.input()) {
                is RuleResult.Rejected -> notice.show(UserMessages.refusal(input.violation.ruleId, input.violation.detail), true)
                is RuleResult.Ok -> when (val with = form.cards(feeName, today)) {
                    is RuleResult.Rejected -> notice.show(UserMessages.refusal(with.violation.ruleId, with.violation.detail), true)
                    is RuleResult.Ok -> model.check(input.value, with.value, editing) { refused, follow ->
                        if (refused != null) notice.show(refused.text, true) else confirming = Saving(input.value, with.value, follow)
                    }
                }
            }
        },
        onDelete = accountId?.let { id -> { model.checkDelete(id) { refused -> if (refused != null) notice.show(refused.text, true, refused.values) else deleting = true } } },
        onToggleDisabled = if (editing) ({ toggling = true }) else null,
        onAddCurrency = { code, done ->
            val job = picker.add(code) { change ->
                notice.show(ActionMessages.of(Action.CURRENCY_ADDED, change), change != com.yourfinanceapp.app.currencies.domain.CurrencyChange.Done)
                done(change == com.yourfinanceapp.app.currencies.domain.CurrencyChange.Done)
            }
            val cancel: () -> Unit = { job.cancel() }
            cancel
        },
        // A form opened for the account that something needs, of one type, creates that one.
        onDebitCard = if (editing || type != null) null else ({ debitCard = true }), payers = forCards, today = today,
    )
    if (debitCard) {
        DebitCardSheet(forCards, rememberDebitCardMaker(), onSaved = { debitCard = false; navigator.back() }, onDismiss = { debitCard = false },
            onNewAccount = { t, name -> debitCard = false; form.type = t; form.hasDebitCard = true; form.debitCard = name })
    }
    confirming?.let { saving ->
        fun save(pendingToo: Boolean) {
            confirming = null
            model.save(saving.input, saving.with, editing, pendingToo) { r ->
                notice.show(r.text, r.error)
                if (r.done) navigator.back()
                // FR-ACC-038 A3: its debts are said one by one where they are seen.
                if (r.done && form.owesAlready && form.severalDebts) navigator.open(com.yourfinanceapp.app.ui.shell.Route.CardPurchases(saving.input.id))
            }
        }
        if (saving.follow != null) CardFollowSheet(saving.follow, onConfirm = ::save, onDismiss = { confirming = null })
        else ConfirmDialog(
            stringResource(if (editing) R.string.acc_confirm_edit else R.string.acc_confirm_new), stringResource(R.string.acc_confirm_body),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel), onConfirm = { save(pendingToo = false) }, onDismiss = { confirming = null },
        )
    }
    if (toggling && accountId != null) {
        val disable = !form.disabled
        ConfirmDialog(
            stringResource(if (disable) R.string.acc_confirm_disable else R.string.acc_confirm_enable),
            stringResource(if (disable) R.string.acc_confirm_disable_body else R.string.acc_confirm_enable_body),
            stringResource(if (disable) R.string.acc_disable else R.string.acc_enable), stringResource(R.string.action_cancel),
            onConfirm = { toggling = false; model.setDisabled(accountId, disable) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } },
            onDismiss = { toggling = false }, destructive = disable,
        )
    }
    if (deleting && accountId != null) {
        ConfirmDialog(
            stringResource(R.string.acc_confirm_delete), stringResource(R.string.acc_confirm_delete_body), stringResource(R.string.acc_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(accountId) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } },
            onDismiss = { deleting = false }, destructive = true,
        )
    }
}
