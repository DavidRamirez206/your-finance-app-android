package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.AmountExpression
import com.yourfinanceapp.rules.money.NumberFormat

/** An account as the form offers it. */
data class AccountOption(val id: String, val name: String, val type: AccountType, val currency: String, val color: String, val balanceMinor: Long,
    /** BR-ACC-025: someone besides its owner is in it; [mine] is false when it is another member's. */
    val joint: Boolean = false, val mine: Boolean = true,
    /** The limit of a credit card. */
    val creditLimitMinor: Long? = null,
) {
    /** BR-ACC-004: what can still leave the account; null when it has no floor. */
    val availableMinor: Long? get() = when {
        !type.isDebt -> balanceMinor
        type == AccountType.CREDIT_CARD && creditLimitMinor != null -> balanceMinor + creditLimitMinor
        else -> null
    }
}

/** A category as the form offers it: [path] is "Parent › Child" for a subcategory, [name] its own name. */
data class CategoryOption(val id: String, val path: String, val type: TransactionType, val icon: String, val parentId: String? = null, val name: String = path)

data class NamedOption(val id: String, val name: String, val color: String? = null)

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
    /** DEC-173: the user's currencies, for the currency of a credit card purchase. */
    val currencies: List<String> = emptyList(),
) {
    /** BR-ACC-019: no income is recorded in a joint account; money enters it by a transfer. */
    fun accountsFor(type: TransactionType): List<AccountOption> = if (type == TransactionType.INCOME) accounts.filter { !it.joint } else accounts

    /** The same choices without the joint accounts, for what is only the user's: debts (BR-ACC-020). */
    fun withoutJoint(): TransactionOptions = copy(accounts = accounts.filter { !it.joint })
}

/** Which amount the keypad types: the amount, or the amount received by a transfer between currencies. */
enum class AmountTarget { AMOUNT, RECEIVED, GROSS }

/**
 * The new transaction as the user fills it (UI-TRX-004, UI-TRX-005). Amounts are typed on the calculator
 * keypad as expressions (BR-XCT-001) and evaluated by the shared rule; the date is never chosen (BR-TRX-007).
 */
class TransactionForm(private val format: NumberFormat, initialAccount: String? = null) {
    var type by mutableStateOf(TransactionType.EXPENSE)
        private set
    var amount by mutableStateOf("")
        private set
    var received by mutableStateOf("")
        private set
    var gross by mutableStateOf("")
        private set
    var target by mutableStateOf(AmountTarget.AMOUNT)

    /**
     * DEC-179: between currencies the amount received is computed with the stored rate of the day, never typed.
     * [conversion] says which rate was used ("1 USD = 4,100.00 COP · 12 Dec"), or null while there is none.
     */
    var conversion by mutableStateOf<String?>(null)
    var noRate by mutableStateOf(false)

    /**
     * DEC-173: a credit card purchase made in another currency: the amount is typed in [purchaseCurrency] and
     * recorded in the card's currency, converted at the stored rate of the day ([purchaseConverted]).
     */
    var purchaseCurrency by mutableStateOf<String?>(null)
    var purchaseConverted by mutableStateOf<Long?>(null)
    var purchaseRate by mutableStateOf<String?>(null)

    /** Whether the amount is typed in another currency than the account's. */
    fun foreignPurchase(options: TransactionOptions): Boolean =
        purchaseCurrency != null && allowsInstallments(options) && type == TransactionType.EXPENSE && purchaseCurrency != account(options)?.currency

    fun setConverted(minor: Long?) {
        received = minor?.let { format.format(it).replace(format.thousands.toString(), "") }.orEmpty()
    }
    var accountId by mutableStateOf(initialAccount)
    var toAccountId by mutableStateOf<String?>(null)
    var categoryId by mutableStateOf<String?>(null)
    var note by mutableStateOf("")
    val tagIds = mutableStateListOf<String>()
    var personId by mutableStateOf<String?>(null)
    var method by mutableStateOf<PaymentMethod?>(null)
    var warrantyMonths by mutableStateOf("")
    var warrantyProduct by mutableStateOf("")
    var installments by mutableIntStateOf(1)
    /** DEC-190: the itemized operating costs of an income with a gross amount. */
    val costs = mutableStateListOf<com.yourfinanceapp.rules.ledger.OperatingCost>()

    /** DEC-190: with a gross amount the net amount is not typed; it is the gross amount minus the costs. */
    val grossMode: Boolean get() = type == TransactionType.INCOME && gross.isNotBlank()

    /** The net amount of the gross amount and its costs; null while the gross amount is not a finished number. */
    fun netFromGross(): Long? = preview(gross)?.let { com.yourfinanceapp.rules.ledger.OperatingCosts.net(it, costs) }

    /** The net amount as the form shows it: computed in gross mode, typed otherwise. */
    val shownAmount: String get() = if (grossMode) netFromGross()?.let { format.format(it).replace(format.thousands.toString(), "") }.orEmpty() else amount

    val decimal: Char get() = format.decimal

    fun choose(newType: TransactionType) {
        if (newType == type) return
        type = newType
        // A category of the other type, a method the type does not allow, or a transfer's second account no longer apply.
        categoryId = null
        if (method?.allowedFor(newType) == false) method = null
        if (newType != TransactionType.TRANSFER) { toAccountId = null; received = ""; if (target == AmountTarget.RECEIVED) target = AmountTarget.AMOUNT }
        if (newType != TransactionType.INCOME) { gross = ""; costs.clear(); if (target == AmountTarget.GROSS) target = AmountTarget.AMOUNT }
        if (newType != TransactionType.EXPENSE) { warrantyMonths = ""; warrantyProduct = ""; purchaseCurrency = null; purchaseConverted = null }
        if (newType == TransactionType.INCOME) installments = 1
    }

    private fun current(): String = when (target) { AmountTarget.AMOUNT -> amount; AmountTarget.RECEIVED -> received; AmountTarget.GROSS -> gross }

    private fun set(text: String) = when (target) {
        AmountTarget.AMOUNT -> amount = text
        AmountTarget.RECEIVED -> received = text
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

    /** A transfer between currencies needs the amount the destination receives (BR-TRX-002). */
    fun needsReceived(options: TransactionOptions): Boolean {
        val from = account(options) ?: return false
        val to = toAccount(options) ?: return false
        return type == TransactionType.TRANSFER && from.currency != to.currency
    }

    /** Installments only on credit card expenses (BR-TRX-022). */
    fun allowsInstallments(options: TransactionOptions): Boolean =
        (type == TransactionType.EXPENSE || type == TransactionType.TRANSFER) && account(options)?.type == AccountType.CREDIT_CARD

    /** FR-TRX-025: the latest transaction of its accounts, loaded to be edited in every field. */
    fun fill(t: com.yourfinanceapp.app.core.db.TransactionEntity, tags: List<String>, operatingCosts: List<com.yourfinanceapp.rules.ledger.OperatingCost> = emptyList()) {
        fun text(minor: Long) = format.format(minor).replace(format.thousands.toString(), "")
        type = TransactionType.fromCode(t.type)
        amount = text(t.amountMinor)
        val transfer = type == TransactionType.TRANSFER
        accountId = if (transfer) t.sourceAccountId else t.accountId
        toAccountId = t.destinationAccountId
        received = t.destinationAmountMinor?.let(::text).orEmpty()
        gross = t.grossAmountMinor?.let(::text).orEmpty()
        categoryId = t.categoryId
        note = t.note.orEmpty()
        tagIds.clear(); tagIds.addAll(tags)
        personId = t.counterpartyId
        method = t.paymentMethod?.let { PaymentMethod.fromCode(it) }
        warrantyMonths = t.warrantyMonths?.toString().orEmpty()
        warrantyProduct = t.warrantyProduct.orEmpty()
        installments = t.installments
        costs.clear(); costs.addAll(operatingCosts)
        target = if (t.grossAmountMinor != null && type == TransactionType.INCOME) AmountTarget.GROSS else AmountTarget.AMOUNT
    }

    /** The input, or the first refusal of the amounts typed here; every other rule is checked by the use case. */
    fun input(options: TransactionOptions): RuleResult<TransactionInput> {
        val grossFirst = grossMode
        val amountMinor = if (grossFirst) {
            val net = when (val r = evaluate(gross)) { is RuleResult.Ok -> com.yourfinanceapp.rules.ledger.OperatingCosts.net(r.value, costs); is RuleResult.Rejected -> return r }
            if (net <= 0) return RuleResult.rejected("BR-TRX-023", "operating costs reach the gross amount")
            net
        } else {
            if (amount.isBlank()) return RuleResult.rejected("BR-TRX-001", "amount must be greater than 0")
            val typed = when (val r = evaluate(amount)) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
            // DEC-173: a purchase in another currency is recorded converted into the card's.
            if (foreignPurchase(options)) purchaseConverted ?: return RuleResult.rejected("BR-TRX-002", "no stored rate for the purchase currency") else typed
        }
        val receivedMinor = if (needsReceived(options)) {
            if (received.isBlank()) return RuleResult.rejected("BR-TRX-002", "the destination amount is required")
            when (val r = evaluate(received)) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        } else null
        val grossMinor = if (type == TransactionType.INCOME && gross.isNotBlank()) {
            when (val r = evaluate(gross)) { is RuleResult.Ok -> r.value; is RuleResult.Rejected -> return r }
        } else null
        val months = warrantyMonths.trim().takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: return RuleResult.rejected("BR-WAR-001", "warranty is 1 to 120 months") }
        val transfer = type == TransactionType.TRANSFER
        return RuleResult.ok(
            TransactionInput(
                type = type,
                amountMinor = amountMinor,
                accountId = if (transfer) null else accountId,
                sourceAccountId = if (transfer) accountId else null,
                destinationAccountId = if (transfer) toAccountId else null,
                destinationAmountMinor = receivedMinor,
                categoryId = if (transfer) null else categoryId,
                note = note.trim().ifEmpty { null },
                tagIds = tagIds.toList(),
                counterpartyId = if (transfer) null else personId,
                paymentMethod = method,
                warrantyMonths = months,
                warrantyProduct = warrantyProduct.trim().ifEmpty { null }.takeIf { months != null },
                grossAmountMinor = grossMinor,
                installments = if (allowsInstallments(options)) installments else 1,
                operatingCosts = if (grossFirst) costs.toList() else emptyList(),
            ),
        )
    }

    companion object {
        const val DELETE = "⌫"
        const val CLEAR = "C"
        const val EQUALS = "="
        /** A long expression is not an amount anyone types; it also keeps the evaluation cheap. */
        const val MAX_LENGTH = 40
    }
}
