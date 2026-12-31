package com.yourfinanceapp.app.ui.accounts

import com.yourfinanceapp.app.ui.transactions.undone
import com.yourfinanceapp.rules.RuleResult
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.attempt
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.app.ui.transactions.TransactionRows
import com.yourfinanceapp.rules.account.BalanceChart
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

/** FR-ACC-007: every account, own and joint, as the list shows it. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountsViewModel @Inject constructor(
    private val db: AppDatabase,
    @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
) : ViewModel() {
    val accounts: StateFlow<List<AccountEntity>?> = db.ledger().observeAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** BR-ACC-032: what the pockets of each account hold. */
    val pocketed: StateFlow<Map<String, Long>> = db.pockets().observePocketed().map { all -> all.associate { it.accountId to it.amountMinor } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val prefs = context.getSharedPreferences("accounts_totals", android.content.Context.MODE_PRIVATE)
    private val chosen = MutableStateFlow(prefs.getString(KEY, null)?.split(',')?.filter { it.isNotBlank() })

    /** DEC-201: the user's currencies, with their names, to choose from. */
    val currencies: StateFlow<List<com.yourfinanceapp.app.core.db.CurrencyEntity>> = db.currencies().observeOwned().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** DEC-201: the balance of every enabled account in the local currency, and each chosen currency's own total. */
    val totals: StateFlow<AccountTotals?> = combine(db.ledger().observeAccounts(), db.currencies().observeOwned(), chosen, db.currencies().observeLastFetch()) { list, owned, picked, _ -> Triple(list, owned, picked) }
        .mapLatest { (list, owned, picked) -> totalsOf(list, owned, picked) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun totalsOf(list: List<AccountEntity>, owned: List<com.yourfinanceapp.app.core.db.CurrencyEntity>, picked: List<String>?): AccountTotals {
        val live = list.filterNot { it.disabled }
        val local = owned.firstOrNull { it.isLocal }?.code ?: live.firstOrNull()?.currency.orEmpty()
        val rates = com.yourfinanceapp.app.currencies.domain.DeviceRates(db)
        val today = java.time.LocalDate.now()
        val byCurrency = live.groupBy { it.currency }.mapValues { (_, a) -> a.sumOf { it.balanceMinor } }
        var localMinor = 0L
        val missing = mutableListOf<String>()
        byCurrency.forEach { (currency, sum) ->
            val converted = rates.propose(sum, currency, local, today)
            if (converted == null) missing += currency else localMinor += converted
        }
        val codes = owned.map { it.code }.toSet()
        // Until the user chooses, the currencies with accounts, the local one first.
        val shown = (picked?.filter { it in codes } ?: (listOf(local) + byCurrency.keys.sorted()).distinct().filter { it in codes || it in byCurrency }).take(MAX_SHOWN)
        return AccountTotals(local, localMinor, missing.sorted(), shown.map { it to (byCurrency[it] ?: 0L) })
    }

    /** DEC-201: at most [MAX_SHOWN] currencies; false when the choice is already full. */
    fun toggle(code: String): Boolean {
        val now = totals.value?.byCurrency?.map { it.first } ?: emptyList()
        val next = if (code in now) now - code else if (now.size >= MAX_SHOWN) return false else now + code
        prefs.edit().putString(KEY, next.joinToString(",")).apply()
        chosen.value = next
        return true
    }

    companion object {
        const val MAX_SHOWN = 3
        private const val KEY = "currencies"
    }
}

/** DEC-201: [localMinor] is every enabled account in [local]; [missing] lists currencies without a stored rate, left out of it. */
data class AccountTotals(val local: String, val localMinor: Long, val missing: List<String>, val byCurrency: List<Pair<String, Long>>)


/**
 * UI-ACC-001: the account, its 30-day chart and its 5 newest transactions; of a credit card, what it asks for and what it costs,
 * [book] (FR-ACC-035), the purchase of which its statement has only the interest, when there are others (FR-ACC-043), and what
 * it was created owing that nobody said how is paid (FR-ACC-038).
 */
data class AccountDetail(
    val account: AccountEntity, val chart: BalanceChart?, val latest: List<TransactionRow>, val pocketedMinor: Long = 0, val book: CardBook? = null, val unsaidMinor: Long = 0,
    val onlyOf: CardPurchase? = null,
)

@HiltViewModel
class AccountDetailViewModel @Inject constructor(
    private val db: AppDatabase,
    private val accounts: AccountUseCases,
    private val names: DefaultCategoryNames,
    private val transactions: com.yourfinanceapp.app.transactions.domain.TransactionUseCases,
    private val cardDebts: com.yourfinanceapp.app.accounts.domain.CardDebtUseCases,
) : ViewModel() {
    private val _detail = MutableStateFlow<AccountDetail?>(null)
    val detail: StateFlow<AccountDetail?> = _detail.asStateFlow()
    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()
    private var watching: String? = null

    /** FR-TRX-034: what the bank gave the card for its purchases. */
    fun cashback(accountId: String, amountMinor: Long, done: (com.yourfinanceapp.app.ui.transactions.HistoryResult) -> Unit) = viewModelScope.launch {
        val r = transactions.cardCashback(accountId, amountMinor)
        done(com.yourfinanceapp.app.ui.transactions.HistoryResult(com.yourfinanceapp.app.core.ActionMessages.of(com.yourfinanceapp.app.core.Action.CARD_CASHBACK_RECORDED, r), r is RuleResult.Rejected, (r as? RuleResult.Ok)?.value))
    }

    suspend fun undo(id: String): Pair<Int, Boolean> = transactions.undone(id)

    /** DEC-177: a disabled account is offered again. */
    fun enable(accountId: String, onResult: (AccountSaved) -> Unit) = viewModelScope.launch {
        val r = accounts.enable(accountId)
        onResult(AccountSaved(if (r is RuleResult.Ok) com.yourfinanceapp.app.R.string.acc_enabled_done else com.yourfinanceapp.app.core.UserMessages.refusal((r as RuleResult.Rejected).violation.ruleId, r.violation.detail), r is RuleResult.Rejected, r is RuleResult.Ok))
    }

    fun watch(accountId: String) {
        if (watching == accountId) return
        watching = accountId
        viewModelScope.launch {
            combine(db.ledger().observeAccounts(), db.ledger().observeHistory(), db.pockets().observe(accountId), DataChanges.observePlans(db)) { list, history, _, _ -> list to history }.collectLatest { (list, history) ->
                val account = list.firstOrNull { it.id == accountId }
                if (account == null) { _gone.value = true; return@collectLatest }
                val rows = TransactionRows.of(db, names)
                val latest = history.filter { it.accountId == accountId || it.sourceAccountId == accountId || it.destinationAccountId == accountId }.take(5)
                    .map { rows.of(it, inAccount = accountId) }
                val book = attempt { accounts.cardBook(accountId) }.getOrNull()
                val onlyOf = book?.saidLeft?.interestOnly?.takeIf { book.charges.size > 1 }?.let { id -> attempt { db.purchasesOf(accountId, book, names) }.getOrNull()?.firstOrNull { it.charge.id == id } }
                _detail.value = AccountDetail(account, attempt { accounts.chart(accountId) }.getOrNull(), latest, db.pockets().pocketedMinor(accountId), book, attempt { cardDebts.unsaidDebt(accountId) }.getOrNull() ?: 0, onlyOf)
            }
        }
    }
}
