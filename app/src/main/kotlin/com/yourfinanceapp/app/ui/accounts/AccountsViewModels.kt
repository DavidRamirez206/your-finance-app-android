package com.yourfinanceapp.app.ui.accounts

import com.yourfinanceapp.rules.RuleResult
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.rules.account.BalanceChart
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** FR-ACC-007: every account, own and joint, as the list shows it. */
@HiltViewModel
class AccountsViewModel @Inject constructor(db: AppDatabase) : ViewModel() {
    val accounts: StateFlow<List<AccountEntity>?> = db.ledger().observeAccounts().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** UI-ACC-001: the account, its 30-day chart and its 5 newest transactions. */
data class AccountDetail(val account: AccountEntity, val chart: BalanceChart?, val latest: List<TransactionRow>)

@HiltViewModel
class AccountDetailViewModel @Inject constructor(
    private val db: AppDatabase,
    private val accounts: AccountUseCases,
    private val names: DefaultCategoryNames,
) : ViewModel() {
    private val _detail = MutableStateFlow<AccountDetail?>(null)
    val detail: StateFlow<AccountDetail?> = _detail.asStateFlow()
    private val _gone = MutableStateFlow(false)
    val gone: StateFlow<Boolean> = _gone.asStateFlow()
    private var watching: String? = null

    /** DEC-177: a disabled account is offered again. */
    fun enable(accountId: String, onResult: (AccountSaved) -> Unit) = viewModelScope.launch {
        val r = accounts.enable(accountId)
        onResult(AccountSaved(if (r is RuleResult.Ok) com.yourfinanceapp.app.R.string.acc_enabled_done else com.yourfinanceapp.app.core.UserMessages.refusal((r as RuleResult.Rejected).violation.ruleId, r.violation.detail), r is RuleResult.Rejected, r is RuleResult.Ok))
    }

    fun watch(accountId: String) {
        if (watching == accountId) return
        watching = accountId
        viewModelScope.launch {
            combine(db.ledger().observeAccounts(), db.ledger().observeHistory()) { list, history -> list to history }.collectLatest { (list, history) ->
                val account = list.firstOrNull { it.id == accountId }
                if (account == null) { _gone.value = true; return@collectLatest }
                val categories = db.ledger().categories().associateBy { it.id }
                val byId = list.associateBy { it.id }
                val latest = history.filter { it.accountId == accountId || it.sourceAccountId == accountId || it.destinationAccountId == accountId }.take(5).map { t ->
                    val c = categories[t.categoryId]
                    TransactionRow(t.id, t.type, c?.let(names::nameOf), c?.icon, byId[t.accountId ?: t.sourceAccountId]?.name, byId[t.destinationAccountId]?.name,
                        t.amountMinor, t.currency, t.note, t.recordedAt, t.recordedZone)
                }
                _detail.value = AccountDetail(account, runCatching { accounts.chart(accountId) }.getOrNull(), latest)
            }
        }
    }
}
