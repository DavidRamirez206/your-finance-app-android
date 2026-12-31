package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.app.currencies.domain.DatedRate
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.currencies.domain.between
import com.yourfinanceapp.rules.category.Categories
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardUse
import com.yourfinanceapp.rules.account.CreditCards
import com.yourfinanceapp.rules.account.PayingAccount
import com.yourfinanceapp.rules.account.PaymentChange
import com.yourfinanceapp.rules.interest.Amortization
import com.yourfinanceapp.rules.interest.Installment
import com.yourfinanceapp.rules.interest.PlanTerms
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.account.Pockets
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.AmountExpression
import com.yourfinanceapp.rules.money.NumberFormat

/** An account as the form offers it. */
data class AccountOption(val id: String, val name: String, val type: AccountType, val currency: String, val color: String, val balanceMinor: Long,
    /** BR-ACC-025: someone besides its owner is in it; [mine] is false when it is another member's. */
    val joint: Boolean = false, val mine: Boolean = true,
    /** The limit of a credit card. */
    val creditLimitMinor: Long? = null,
    /** BR-ACC-012: what a credit card charges each month for purchases and for cash advances. */
    val purchaseRate: java.math.BigDecimal? = null, val advanceRate: java.math.BigDecimal? = null,
    /** DEC-247: the user's debit cards that spend from it. */
    val debitCards: List<DebitCardOption> = emptyList(),
    /** BR-ACC-028: what of its debt is paid by installments still pending. */
    val inInstallmentsMinor: Long = 0,
    /** BR-ACC-032: what its pockets set aside. */
    val pocketedMinor: Long = 0,
    /** BR-ACC-035: the pockets that take part of each new income, by name, with their percentage. */
    val incomeShares: List<Pair<String, java.math.BigDecimal>> = emptyList(),
    /** BR-ACC-034: when what is bought with a credit card is paid. */
    val cycle: com.yourfinanceapp.rules.account.CardCycle? = null,
    /** BR-ACC-037: how a credit card charges, and what it proposes. */
    val charging: CardCharging = CardCharging(),
    /** DEC-177: closed by the user, so nothing new is recorded in it. */
    val closed: Boolean = false,
    /** FR-ACC-037: what a credit card owes, to say how its payments change; null where nothing is recorded with it. */
    val book: CardBook? = null,
) {
    /** BR-ACC-027: whether a debit card can be registered here to pay with: a savings, checking or general account without one of the user. */
    val takesDebitCard: Boolean get() = type.acceptsDebitCard && debitCards.isEmpty()

    /** DEC-235: what is suggested to pay from it: its debit card, for an expense. */
    fun suggestedMethod(type: TransactionType): PaymentMethod? = PaymentMethod.DEBIT_CARD.takeIf { type == TransactionType.EXPENSE && debitCards.isNotEmpty() }

    /** BR-ACC-004: what can still leave the account; null when it has no floor. */
    val availableMinor: Long? get() = when {
        !type.isDebt -> Pockets.availableMinor(balanceMinor, pocketedMinor)
        type == AccountType.CREDIT_CARD && creditLimitMinor != null -> balanceMinor + creditLimitMinor
        else -> null
    }

    /** What it can pay now. */
    val payableMinor: Long get() = availableMinor ?: balanceMinor
}

/** BR-ACC-028: which of them is proposed to pay [amountMinor] of a debt in [currency]: the usual one, [usualId], while what it can pay is enough. */
fun List<AccountOption>.payer(currency: String, amountMinor: Long, usualId: String?): String? =
    CreditCards.payer(map { PayingAccount(it.id, it.currency, it.payableMinor) }, currency, amountMinor, usualId)

/** A category as the form offers it: [path] is "Parent › Child" for a subcategory, [name] its own name; [both] serves for income and expense. */
data class CategoryOption(
    val id: String, val path: String, val type: TransactionType, val icon: String, val parentId: String? = null, val name: String = path, val both: Boolean = false,
    /** The default category of the interest of cards and loans, where paying the debt itself does not go (DEC-236). */
    val interest: Boolean = false,
) {
    /** BR-CAT-008, BR-CAT-011. */
    fun serves(wanted: TransactionType): Boolean = Categories.serves(wanted.code, type.code, both)
}

/** The account, the payment method and the debit card of a record. */
data class LastUse(val accountId: String, val method: PaymentMethod?, val debitCardId: String? = null)

/** A debit card of the user (DEC-280). */
data class DebitCardOption(val id: String, val name: String)

data class NamedOption(val id: String, val name: String, val color: String? = null, /** What a contact is; null for anything else. */ val kind: com.yourfinanceapp.rules.counterparty.CounterpartyKind? = null)

/** What the user can choose from; loaded from the device. */
data class TransactionOptions(
    val accounts: List<AccountOption> = emptyList(),
    val categories: List<CategoryOption> = emptyList(),
    val tags: List<NamedOption> = emptyList(),
    /** The people to choose: contacts saved for next times, never banks (DEC-172, DEC-182). */
    val people: List<NamedOption> = emptyList(),
    /** Every person and bank by id, to name the one chosen (one used only this time included). */
    val names: Map<String, String> = emptyMap(),
    /** FR-CAT-007, BR-CAT-005: up to 5 most frequent category ids per type, most used first. */
    val frequent: Map<TransactionType, List<String>> = emptyMap(),
    /** BR-TRX-029: how the user recorded the last income and the last expense by hand. */
    val last: Map<TransactionType, LastUse> = emptyMap(),
    /** False until they are read from the device: an empty list does not mean there are none yet. */
    val loaded: Boolean = false,
    /** What is no longer offered, the categories the user hid and the accounts closed, to name what already has them. */
    val hidden: List<CategoryOption> = emptyList(),
    val closed: List<AccountOption> = emptyList(),
) {
    /** The category [id] by its name, hidden or not. */
    fun category(id: String?): CategoryOption? = categories.firstOrNull { it.id == id } ?: hidden.firstOrNull { it.id == id }

    /** These choices with those of [ids] that are no longer offered to anything else (DEC-195). */
    fun keeping(ids: Collection<String>): TransactionOptions = copy(
        categories = (categories + hidden.filter { it.id in ids }).sortedBy { it.path.lowercase() }, accounts = accounts + closed.filter { it.id in ids },
    )

    /** The account a new record of [type] starts with: the last one used for it, while it is still offered. */
    fun usualAccount(type: TransactionType): String? = last[type]?.accountId?.takeIf { id -> accounts.any { it.id == id } }

    /** The same choices without the joint accounts, for what is only the user's: debts (BR-ACC-020). */
    fun withoutJoint(): TransactionOptions = copy(accounts = accounts.filter { !it.joint })
}

/** Which amount the keypad types: the amount, or the gross amount of an income. */
enum class AmountTarget { AMOUNT, GROSS }

/**
 * FR-TRX-025: the amounts of the movement being edited, as they were typed ([typedMinor], [currency]) and recorded.
 * [convertedMinor] is what the account or the destination got from them. While what they depend on stays, so do they;
 * a new conversion uses the rate of [date], the movement's own.
 */
data class StoredAmounts(
    val typedMinor: Long, val currency: String, val accountId: String?, val toAccountId: String?, val convertedMinor: Long?, val date: java.time.LocalDate,
    /** The day it was recorded, which the day it happened is never later than (BR-TRX-030). */
    val recordedOn: java.time.LocalDate = date,
) : java.io.Serializable

/**
 * The new transaction as the user fills it (UI-TRX-004, UI-TRX-005). Amounts are typed on the calculator
 * keypad as expressions (BR-XCT-001) and evaluated by the shared rule; the day it
 * happened is only chosen when it was another one (BR-TRX-030).
 */
class TransactionForm(private val format: NumberFormat, initialAccount: String? = null) {
    var type by mutableStateOf(TransactionType.EXPENSE)
        private set
    var amount by mutableStateOf("")
        private set
    var gross by mutableStateOf("")
        private set
    var target by mutableStateOf(AmountTarget.AMOUNT)

    /** DEC-227: the currency chosen for the amount; null types it in the account's. */
    var typedIn by mutableStateOf<String?>(null)

    /** The amounts of the movement being edited; null for a new one. */
    var stored by mutableStateOf<StoredAmounts?>(null)
        private set

    /** The amount of a transfer is in the currency of its source, and a gross amount in the account's (BR-TRX-027). */
    val choosesCurrency: Boolean get() = type != TransactionType.TRANSFER && !grossMode

    /** The currency the amount is typed in: the chosen one or the account's; null until there is either. */
    fun amountCurrency(options: TransactionOptions): String? = typedIn?.takeIf { choosesCurrency } ?: account(options)?.currency

    /** What has to be converted to be recorded: the typed currency and the account's, or those of the two accounts of a transfer. */
    fun conversion(options: TransactionOptions): Pair<String, String>? {
        val from = amountCurrency(options) ?: return null
        val to = (if (type == TransactionType.TRANSFER) toAccount(options) else account(options))?.currency ?: return null
        return (from to to).takeIf { from != to }
    }

    /** BR-TRX-030: the day it happened; null while it is the day it is recorded. */
    var occurredOn by mutableStateOf<java.time.LocalDate?>(null)

    /** What was already recorded is being corrected; it is not a new movement. */
    val editing: Boolean get() = stored != null

    /** The day it counts in: the one chosen, or the one it is recorded. */
    fun day(today: java.time.LocalDate): java.time.LocalDate = occurredOn ?: recordedOn(today)
    fun recordedOn(today: java.time.LocalDate): java.time.LocalDate = stored?.recordedOn ?: today
    fun happenedOn(day: java.time.LocalDate, today: java.time.LocalDate) { occurredOn = day.takeIf { it != recordedOn(today) } }

    var accountId by mutableStateOf(initialAccount)

    /** The account the app put by itself (BR-TRX-029), which a change of type proposes again; one the user chose stays. */
    private var proposedAccount by mutableStateOf<String?>(null)

    fun proposeAccount(id: String?) { accountId = id; proposedAccount = id }

    /** BR-TRX-028: an expense is paid from an account or with a credit card. */
    fun paysFrom(options: TransactionOptions): PaySource = PaySource.of(account(options))
    var toAccountId by mutableStateOf<String?>(null)
    var categoryId by mutableStateOf<String?>(null)
    var note by mutableStateOf("")
    val tagIds = mutableStateListOf<String>()
    var personId by mutableStateOf<String?>(null)
    val payment = MethodChoice()
    var method: PaymentMethod? by payment::method
    /** The method of the movement being edited, which it can go on with while it stays in its account. */
    private var storedMethod by mutableStateOf<PaymentMethod?>(null)
    var warrantyMonths by mutableStateOf("")
    var warrantyProduct by mutableStateOf("")
    /** BR-ACC-037: what the card remembers for what is being recorded, while the user does not say another number. */
    private var proposedInstallments by mutableIntStateOf(1)
    private var chosenInstallments by mutableStateOf<Int?>(null)
    var installments: Int
        get() = chosenInstallments ?: proposedInstallments
        set(value) { chosenInstallments = value }
    /** Whether the card charges interest for a purchase in one installment (BR-ACC-037), and what the user says of this one. */
    private var proposedInterestInOne by mutableStateOf(false)
    private var chosenInterestInOne by mutableStateOf<Boolean?>(null)
    /** What the shop or the bank offers in several installments. */
    private var interestFree by mutableStateOf(false)

    /** BR-TRX-032: whether the card charges interest for the purchase: in several installments it does and in one only if the card does, unless the user says otherwise. */
    var interest: Boolean
        get() = if (installments > 1) !interestFree else chosenInterestInOne ?: proposedInterestInOne
        set(value) { if (installments > 1) interestFree = !value else chosenInterestInOne = value }

    /** FR-ACC-033: what the user says here is kept for the card, as [kept] tells. */
    var always by mutableStateOf(false)
    /** BR-TRX-033: what the bank charged for the transfer, in the currency of its source. */
    var transferCost by mutableStateOf("")
    /** DEC-190: the itemized operating costs of an income with a gross amount. */
    val costs = mutableStateListOf<com.yourfinanceapp.rules.ledger.OperatingCost>()

    /** DEC-190: with a gross amount the net amount is not typed; it is the gross amount minus the costs. */
    val grossMode: Boolean get() = type == TransactionType.INCOME && gross.isNotBlank()

    /** The net amount of the gross amount and its costs; null while the gross amount is not a finished number. */
    fun netFromGross(): Long? = preview(gross)?.let { com.yourfinanceapp.rules.ledger.OperatingCosts.net(it, costs) }

    /** The net amount as the form shows it: computed in gross mode, typed otherwise. */
    val shownAmount: String get() = if (grossMode) netFromGross()?.let { format.format(it).replace(format.thousands.toString(), "") }.orEmpty() else amount

    val decimal: Char get() = format.decimal

    fun choose(newType: TransactionType, options: TransactionOptions = TransactionOptions()) {
        if (newType == type) return
        type = newType
        if (newType != TransactionType.TRANSFER && proposedAccount != null && accountId == proposedAccount) proposeAccount(options.usualAccount(newType))
        // A category that does not serve for the type, a method it does not allow, or a transfer's second account no longer apply.
        if (options.categories.firstOrNull { it.id == categoryId }?.serves(newType) != true) categoryId = null
        if (method?.allowedFor(newType) == false) method = null
        if (newType != TransactionType.TRANSFER) { toAccountId = null; transferCost = "" } else typedIn = null
        if (newType != TransactionType.INCOME) { gross = ""; costs.clear(); if (target == AmountTarget.GROSS) target = AmountTarget.AMOUNT }
        if (newType != TransactionType.EXPENSE) { warrantyMonths = ""; warrantyProduct = ""; interestFree = false; chosenInterestInOne = null }
        // Another kind of movement starts with the installments the card has for it.
        if (newType == TransactionType.INCOME || !editing) { chosenInstallments = null; proposedInstallments = 1; always = false }
    }

    private fun current(): String = when (target) { AmountTarget.AMOUNT -> amount; AmountTarget.GROSS -> gross }

    private fun set(text: String) = when (target) {
        AmountTarget.AMOUNT -> amount = text
        AmountTarget.GROSS -> gross = text
    }

    /** A key of the keypad: digits, the decimal separator, + − × ÷ ( ), delete, clear and "=". */
    fun key(key: String) {
        val text = current()
        when (key) {
            DELETE -> set(text.dropLast(1))
            CLEAR -> set("")
            EQUALS -> (evaluate(text) as? RuleResult.Ok)?.let { set(format.format(it.value).replace(format.thousands.toString(), "")) }
            else -> if (text.length < MAX_LENGTH) set(com.yourfinanceapp.app.ui.components.AmountKeys.type(text, key, format))
        }
    }

    /** The amount typed so far, evaluated; null while it is empty or not finished. */
    fun preview(text: String = current()): Long? = (evaluate(text) as? RuleResult.Ok)?.value

    fun evaluate(text: String): RuleResult<Long> = AmountExpression.evaluate(text, format)

    fun account(options: TransactionOptions): AccountOption? = options.accounts.firstOrNull { it.id == accountId }
    fun toAccount(options: TransactionOptions): AccountOption? = options.accounts.firstOrNull { it.id == toAccountId }

    /** Installments only on credit card expenses and cash advances (BR-TRX-022). */
    fun allowsInstallments(options: TransactionOptions): Boolean =
        (type == TransactionType.EXPENSE || type == TransactionType.TRANSFER) && account(options)?.type == AccountType.CREDIT_CARD

    /** How it can be paid from the chosen account. */
    fun methods(options: TransactionOptions): List<PaymentMethod> = account(options).methods(type, storedMethod.takeIf { stored?.accountId == accountId })

    /**
     * DEC-178, DEC-230, DEC-235: the method follows the account. An expense suggests its debit card; a cash advance, what
     * its destination takes: cash into a cash account and bank transfer into any other.
     */
    fun followAccounts(options: TransactionOptions) {
        val from = account(options) ?: return
        val to = toAccount(options)?.type.takeIf { isAdvance(options) }
        // BR-TRX-029: without a debit card, the method the user last paid with from this same account.
        val usual = options.last[type]?.takeIf { stored == null && it.accountId == from.id }?.method?.takeIf { it in methods(options) }
        payment.follow(methods(options), if (to == null) from.suggestedMethod(type) ?: usual else if (to == AccountType.CASH) PaymentMethod.CASH else PaymentMethod.BANK_TRANSFER)
        payment.followCards(from.debitCards, options.last[type]?.takeIf { it.accountId == from.id }?.debitCardId)
        // BR-ACC-037: only a new movement takes what the card remembers.
        val remembered = if (!editing && allowsInstallments(options)) from.charging else CardCharging()
        proposedInstallments = remembered.installments(use(options))
        proposedInterestInOne = remembered.interestInOne
    }

    /** BR-ACC-037: what the card is used for. */
    fun use(options: TransactionOptions): CardUse = CardUse.of(isAdvance(options), abroad = type == TransactionType.EXPENSE && conversion(options) != null)

    /**
     * FR-ACC-033 A1: what the card would remember from now on with what the user says here: the installments of a cash
     * advance or of a purchase in another currency, or else the interest of one in one installment; null when it is what
     * it already remembers.
     */
    fun kept(options: TransactionOptions): CardCharging? {
        val card = account(options)?.takeIf { !editing && allowsInstallments(options) }?.charging ?: return null
        val use = use(options)
        return when {
            use != CardUse.PURCHASE && installments != card.installments(use) -> card.remember(use, installments)
            use != CardUse.ADVANCE && installments == 1 && interest != card.interestInOne -> card.copy(interestInOne = interest)
            else -> null
        }
    }

    /** The amount the form opens with, which the user can change. */
    fun propose(minor: Long) { amount = text(minor) }

    private fun text(minor: Long) = format.format(minor).replace(format.thousands.toString(), "")

    /** BR-STA-002, DEC-236: a transfer that pays what a card or a loan owes, which is no expense. */
    fun paysDebt(options: TransactionOptions): Boolean = type == TransactionType.TRANSFER && !isAdvance(options) && toAccount(options)?.type?.isDebt == true

    /** BR-TRX-033: only a new transfer between accounts of the user alone; the cost of one already recorded is a movement of its own. */
    fun takesCost(options: TransactionOptions): Boolean = type == TransactionType.TRANSFER && stored == null && account(options)?.joint == false && toAccount(options)?.joint != true

    /** The cost typed, null without one. */
    fun cost(options: TransactionOptions): RuleResult<Long?> {
        if (!takesCost(options) || transferCost.isBlank()) return RuleResult.ok(null)
        val minor = com.yourfinanceapp.app.ui.debts.parseMinor(format, transferCost) ?: return RuleResult.rejected("BR-TRX-001", "amount must be greater than 0")
        return RuleResult.ok(minor.takeIf { it != 0L })
    }

    /** FR-TRX-029: money a credit card lends, delivered in another account. */
    fun isAdvance(options: TransactionOptions): Boolean = type == TransactionType.TRANSFER && allowsInstallments(options)

    /** What [typedMinor] is in the account: itself, or what it is recorded as when it was typed in another currency. */
    fun inAccount(options: TransactionOptions, typedMinor: Long?, current: Exchange?): Long? {
        val exchange = exchange(options, typedMinor, current).takeIf { type != TransactionType.TRANSFER } ?: return typedMinor
        return typedMinor?.let(exchange::convert)
    }

    /** BR-TRX-032: a cash advance always has interest; a purchase, as [interest] says. */
    fun hasInterest(options: TransactionOptions): Boolean = isAdvance(options) || interest

    /** The monthly rate of the chosen card for what is being recorded; null when its account has none. */
    fun cardRate(options: TransactionOptions): java.math.BigDecimal? = account(options)?.let { if (isAdvance(options)) it.advanceRate else it.purchaseRate }

    /** BR-ACC-013: how the card charges what is being recorded; null when it has interest and the rate of the card is missing. */
    fun terms(options: TransactionOptions): PlanTerms? =
        if (!hasInterest(options)) PlanTerms(java.math.BigDecimal.ZERO) else cardRate(options)?.let { account(options)?.charging?.terms(it, isAdvance(options)) }

    /**
     * BR-ACC-013, DEC-230: the installments a card purchase or a cash advance will have, to show them before it is
     * recorded; null for one without interest, and while the amount or the rate of the card is missing.
     */
    fun installmentPlan(options: TransactionOptions, typedMinor: Long?, current: Exchange?, today: java.time.LocalDate): List<Installment>? {
        if (!allowsInstallments(options) || installments == 1 && !hasInterest(options)) return null
        val principal = inAccount(options, typedMinor, current)?.takeIf { it > 0 } ?: return null
        return Amortization.card(principal, installments, terms(options) ?: return null, day(today), account(options)?.cycle)
    }

    /**
     * FR-ACC-037: how the next payment of the card and the one after it change with what is being recorded and its cost;
     * empty while a movement is changed, and while its amount, its rate or that of the card is missing.
     */
    fun paymentChanges(options: TransactionOptions, typedMinor: Long?, current: Exchange?, today: java.time.LocalDate): List<PaymentChange> {
        val book = account(options)?.book?.takeIf { !editing && allowsInstallments(options) } ?: return emptyList()
        val amount = inAccount(options, typedMinor, current)?.takeIf { it > 0 } ?: return emptyList()
        val plan = installmentPlan(options, typedMinor, current, today)
        val charged = when {
            plan != null -> book + CardCharge(NEW_CHARGE, installments, plan)
            installments == 1 && !hasInterest(options) -> book.charged(amount, day(today))
            else -> return emptyList()
        }
        val cost = (cost(options) as? RuleResult.Ok)?.value ?: 0
        return book.changes(if (cost > 0) charged.charged(cost, day(today)) else charged)
    }

    /** FR-TRX-025: the latest transaction of its accounts, loaded to be edited in every field. */
    fun fill(t: com.yourfinanceapp.app.core.db.TransactionEntity, tags: List<String>, operatingCosts: List<com.yourfinanceapp.rules.ledger.OperatingCost> = emptyList()) {
        type = TransactionType.fromCode(t.type)
        val typed = t.originalAmountMinor ?: t.amountMinor
        amount = text(typed)
        typedIn = t.originalCurrency
        val transfer = type == TransactionType.TRANSFER
        accountId = if (transfer) t.sourceAccountId else t.accountId
        toAccountId = t.destinationAccountId
        gross = t.grossAmountMinor?.let(::text).orEmpty()
        categoryId = t.categoryId
        note = t.note.orEmpty()
        tagIds.clear(); tagIds.addAll(tags)
        personId = t.counterpartyId
        method = t.paymentMethod?.let { PaymentMethod.fromCode(it) }
        storedMethod = method
        payment.cardId = t.debitCardId
        warrantyMonths = t.warrantyMonths?.toString().orEmpty()
        warrantyProduct = t.warrantyProduct.orEmpty()
        installments = t.installments
        interestFree = t.interestFree
        chosenInterestInOne = t.interestInOne.takeIf { type == TransactionType.EXPENSE && t.installments == 1 }
        costs.clear(); costs.addAll(operatingCosts)
        stored = StoredAmounts(typed, t.originalCurrency ?: t.currency, accountId, toAccountId,
            convertedMinor = if (transfer) t.destinationAmountMinor else t.amountMinor.takeIf { t.originalCurrency != null },
            date = java.time.Instant.ofEpochMilli(t.happenedAt).atZone(java.time.ZoneId.of(t.recordedZone)).toLocalDate(),
            recordedOn = java.time.Instant.ofEpochMilli(t.recordedAt).atZone(java.time.ZoneId.of(t.recordedZone)).toLocalDate())
        occurredOn = t.occurredOn?.let(java.time.LocalDate::parse)
        target = if (t.grossAmountMinor != null && type == TransactionType.INCOME) AmountTarget.GROSS else AmountTarget.AMOUNT
    }

    /** FR-TRX-030: what was filled is a new movement, which happens when it is recorded. */
    fun repeat() { stored = null; storedMethod = null; occurredOn = null }

    /** Takes out the accounts and the category that [options] no longer offers. */
    fun keepOffered(options: TransactionOptions) {
        if (accountId != null && account(options) == null) accountId = null
        if (toAccountId != null && toAccount(options) == null) toAccountId = null
        if (categoryId != null && options.categories.none { it.id == categoryId }) categoryId = null
    }

    /**
     * What [typedMinor] is recorded with: [current], the exchange of [conversion], or the one the movement being edited
     * already has, while nothing it depends on changed. Null when there is nothing to convert.
     */
    fun exchange(options: TransactionOptions, typedMinor: Long?, current: Exchange?): Exchange? {
        val (from, to) = conversion(options) ?: return null
        val kept = stored?.takeIf { it.typedMinor == typedMinor && it.currency == from && it.accountId == accountId && it.toAccountId == toAccountId && it.date == day(it.recordedOn) }
        return if (kept?.convertedMinor == null) current.between(from, to)
        else Exchange(from, to, DatedRate(Conversion.effectiveRate(kept.typedMinor, kept.convertedMinor), kept.date))
    }

    /** The user chose the currency of the amount; the account's own needs no choice, so the amount follows the account again. */
    fun typeIn(currency: String, options: TransactionOptions) { typedIn = currency.takeIf { it != account(options)?.currency } }

    /**
     * The input, or the first refusal of the amounts typed here; every other rule is checked by the use case. An amount
     * in another currency is recorded with [current], the exchange of [conversion] (BR-TRX-027, FR-CUR-005).
     */
    fun input(options: TransactionOptions, current: Exchange? = null): RuleResult<TransactionInput> {
        val grossFirst = grossMode
        val typedMinor = if (grossFirst) {
            val net = when (val r = evaluate(gross)) { is RuleResult.Ok -> com.yourfinanceapp.rules.ledger.OperatingCosts.net(r.value, costs); is RuleResult.Rejected -> return r }
            if (net <= 0) return RuleResult.rejected("BR-TRX-023", "operating costs reach the gross amount")
            net
        } else {
            if (amount.isBlank()) return RuleResult.rejected("BR-TRX-001", "amount must be greater than 0")
            when (val r = evaluate(amount)) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        }
        val converted = when (val r = exchange(options, typedMinor, current)?.record(typedMinor)) { null -> null; is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        val grossMinor = if (type == TransactionType.INCOME && gross.isNotBlank()) {
            when (val r = evaluate(gross)) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        } else null
        val months = warrantyMonths.trim().takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: return RuleResult.rejected("BR-WAR-001", "warranty is 1 to 120 months") }
        val transfer = type == TransactionType.TRANSFER
        // BR-TRX-028: with several debit cards, which one; what was recorded before without saying it stays so.
        if (!editing && payment.lacksCard(account(options))) return RuleResult.rejected("BR-TRX-028", "card")
        return RuleResult.ok(
            TransactionInput(
                type = type,
                amountMinor = if (transfer) typedMinor else converted ?: typedMinor,
                accountId = if (transfer) null else accountId,
                sourceAccountId = if (transfer) accountId else null,
                destinationAccountId = if (transfer) toAccountId else null,
                destinationAmountMinor = converted.takeIf { transfer },
                categoryId = if (transfer) null else categoryId,
                note = note.trim().ifEmpty { null },
                tagIds = tagIds.toList(),
                counterpartyId = if (transfer) null else personId,
                paymentMethod = method,
                debitCardId = payment.card(),
                warrantyMonths = months,
                warrantyProduct = warrantyProduct.trim().ifEmpty { null }.takeIf { months != null },
                grossAmountMinor = grossMinor,
                installments = if (allowsInstallments(options)) installments else 1,
                interestFree = type == TransactionType.EXPENSE && allowsInstallments(options) && installments > 1 && !interest,
                interestInOne = allowsInstallments(options) && installments == 1 && hasInterest(options),
                operatingCosts = if (grossFirst) costs.toList() else emptyList(),
                occurredOn = occurredOn,
                original = if (transfer || converted == null) null else OriginalAmount.of(typedMinor, amountCurrency(options)),
            ),
        )
    }

    companion object {
        const val DELETE = "⌫"
        const val CLEAR = "C"
        private const val NEW_CHARGE = "new"
        const val EQUALS = "="
        /** A long expression is not an amount anyone types; it also keeps the evaluation cheap. */
        const val MAX_LENGTH = 40
    }
}
