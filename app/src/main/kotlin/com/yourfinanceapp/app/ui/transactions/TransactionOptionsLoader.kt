package com.yourfinanceapp.app.ui.transactions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.pocketedByAccount
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.planned.domain.monthlyRate
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first

/** The accounts the user records in, with what each holds. */
suspend fun loadAccountOptions(db: AppDatabase, disabled: Boolean = false): List<AccountOption> {
    val cards = db.cards().all().filter { it.name != null && it.accountId != null }.groupBy({ it.accountId!! }, { DebitCardOption(it.id, it.name!!) })
    val inPockets = db.pockets().pocketedByAccount()
    val shares = db.pockets().all().filter { it.incomePercent != null }.groupBy({ it.accountId }, { it.name to java.math.BigDecimal(it.incomePercent!!) })
    return db.ledger().observeAccountsOnce().filter { disabled || !it.disabled }.map {
        val card = it.type == AccountType.CREDIT_CARD.code
        AccountOption(it.id, it.name, AccountType.fromCode(it.type), it.currency, it.shownColor, it.balanceMinor, joint = db.sharing().isJoint(it.id), mine = it.ownerId == null, cycle = it.cycle, charging = it.charging, creditLimitMinor = it.creditLimitMinor,
            purchaseRate = if (card) it.monthlyRate() else null, advanceRate = if (card) it.monthlyRate(advance = true) else null, debitCards = cards[it.id].orEmpty(),
            inInstallmentsMinor = if (AccountType.fromCode(it.type).isDebt) db.plans().pendingPrincipal(it.id) else 0, pocketedMinor = inPockets[it.id] ?: 0, incomeShares = shares[it.id].orEmpty(), closed = it.disabled)
    }
}

/**
 * The accounts the user records in, the joint ones of others included (BR-ACC-020), visible categories with their
 * paths, tags, people and the most frequent categories. DEC-177: a disabled account is not offered for new
 * movements; [disabled] includes them, to find the movements they have. Away from the thread that draws.
 */
suspend fun loadTransactionOptions(db: AppDatabase, names: DefaultCategoryNames, categoryCases: CategoryUseCases, disabled: Boolean = false): TransactionOptions = withContext(Dispatchers.Default) {
    val stored = db.ledger().categories()
    val byId = stored.associateBy { it.id }
    fun name(id: String?): String? = byId[id]?.let { names.nameOf(it) }
    val (visible, hidden) = stored.filter { it.type == "income" || it.type == "expense" }.partition { it.visible }.toList().map { list ->
        list.mapNotNull { c ->
            val own = names.nameOf(c) ?: return@mapNotNull null
            val path = c.parentId?.let { parent -> name(parent)?.let { "$it › $own" } } ?: own
            CategoryOption(c.id, path, TransactionType.fromCode(c.type), c.icon, c.parentId, own, both = c.bothTypes, interest = c.defaultKey == InstallmentSchedules.INTEREST_CATEGORY)
        }.sortedBy { it.path.lowercase() }
    }
    val (closed, open) = loadAccountOptions(db, disabled = true).partition { it.closed && !disabled }
    TransactionOptions(
        accounts = open, categories = visible, hidden = hidden, closed = closed,
        tags = db.ledger().tags().map { NamedOption(it.id, it.name, it.color) },
        frequent = listOf(TransactionType.INCOME, TransactionType.EXPENSE).associateWith { t ->
            runCatching { categoryCases.observeChoices(t.code).first().mostFrequent.map { it.id } }.getOrDefault(emptyList())
        },
        last = listOf(TransactionType.INCOME, TransactionType.EXPENSE).mapNotNull { t ->
            val row = db.ledger().lastByHand(t.code) ?: return@mapNotNull null
            row.accountId?.let { id -> t to LastUse(id, PaymentMethod.entries.firstOrNull { it.code == row.paymentMethod }, row.debitCardId) }
        }.toMap(),
        people = db.counterparties().all().filter { it.saved }
            .map { NamedOption(it.id, listOf(it.firstName, it.lastName).filter(String::isNotBlank).joinToString(" "), kind = com.yourfinanceapp.rules.counterparty.CounterpartyKind.ofOrNull(it.kind)) }.sortedBy { it.name.lowercase() },
        names = db.counterparties().all().associate { it.id to listOf(it.firstName, it.lastName).filter(String::isNotBlank).joinToString(" ") },
        loaded = true,
    )
}

/**
 * Keeps [options] up to date while a form is open: a person, account, category or tag added anywhere (Settings,
 * another screen, a download) appears without leaving the form. A failed reload keeps what was shown.
 */
fun kotlinx.coroutines.CoroutineScope.keepOptionsFresh(
    db: AppDatabase,
    options: kotlinx.coroutines.flow.MutableStateFlow<TransactionOptions>,
    load: suspend () -> TransactionOptions,
) = launch {
    com.yourfinanceapp.app.core.db.DataChanges.observe(db).drop(1).collect { options.value = runCatching { load() }.getOrDefault(options.value) }
}
