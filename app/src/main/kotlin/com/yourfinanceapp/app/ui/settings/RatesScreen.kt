package com.yourfinanceapp.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.currencies.domain.RatesRefresh
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.CurrencyPickerSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.WaitDialog
import com.yourfinanceapp.app.ui.currencies.quoteText
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One of the user's currencies and what it is in the local one (DEC-179); without an [exchange], the local one. */
data class RateRow(val code: String, val name: String, val exchange: Exchange?)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RatesViewModel @Inject constructor(private val db: AppDatabase, private val refresher: CurrencyRefresher, private val currencies: CurrencyUseCases) : ViewModel() {
    private val rates = DeviceRates(db)

    /** The local currency first and the others by code, again whenever new rates are stored. */
    fun rows(spanish: Boolean): StateFlow<List<RateRow>?> = db.currencies().observeOwned().combine(db.currencies().observeLastFetch()) { list, _ -> list }.mapLatest { list ->
        val local = list.firstOrNull { it.isLocal }?.code
        list.sortedWith(compareByDescending<CurrencyEntity> { it.isLocal }.thenBy { it.code }).map { c ->
            RateRow(c.code, if (spanish) c.nameEs else c.nameEn, if (c.isLocal || local == null) null else Exchange(c.code, local, rates.rate(c.code, local, LocalDate.now())))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** DEC-200: when the stored rates were last fetched. */
    val lastFetch: StateFlow<Long?> = db.currencies().observeLastFetch().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** DEC-200: the latest rates, from the provider when old; the stored ones keep being used otherwise. */
    fun refresh(done: (RatesRefresh) -> Unit) = viewModelScope.launch {
        _refreshing.value = true
        try { done(refresher.refreshFromProvider()) } finally { _refreshing.value = false }
    }

    /** FR-CUR-007. Cancelling the job stops waiting for the server; what it already did arrives with the next download. */
    fun makeLocal(code: String, done: (CurrencyChange) -> Unit): Job = viewModelScope.launch { done(currencies.makeLocal(code)) }

    /** FR-CUR-002, BR-CUR-004. */
    fun remove(code: String, done: (CurrencyChange) -> Unit): Job = viewModelScope.launch { done(currencies.remove(code)) }
}

/** What the user can do with their currencies. */
class RatesActions(val onRefresh: () -> Unit = {}, val onChangeLocal: () -> Unit = {}, val onAdd: () -> Unit = {}, val onRemove: (String) -> Unit = {})

/** UI-CUR-002: the local currency, which can be changed (DEC-227), the others the user has with their rate, and when the rates are from. */
@Composable
fun RatesScreen(rows: List<RateRow>, actions: RatesActions, lastFetch: Long? = null, refreshing: Boolean = false) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("rates"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        val (locals, others) = rows.partition { it.exchange == null }
        locals.firstOrNull()?.let { local ->
            AppCard(Modifier.fillMaxWidth().testTag("rates-local")) {
                Text(stringResource(R.string.rates_local), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${local.code} · ${local.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cur_local_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SecondaryButton(stringResource(R.string.cur_change_local), actions.onChangeLocal, Modifier.fillMaxWidth().testTag("rates-change-local"), icon = "act_currency")
            }
        }
        Text(stringResource(R.string.cur_yours), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(if (others.isEmpty()) R.string.cur_yours_none else R.string.rates_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        others.forEach { RateCard(it, actions.onRemove) }
        SecondaryButton(stringResource(R.string.cur_add), actions.onAdd, Modifier.fillMaxWidth().testTag("rates-add"), icon = "act_add")
        LastUpdate(lastFetch, refreshing, actions.onRefresh)
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun RateCard(row: RateRow, onRemove: (String) -> Unit) {
    AppCard(Modifier.fillMaxWidth().testTag("rate-${row.code}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${row.code} · ${row.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val quote = row.exchange?.quote
                if (quote == null) Text(stringResource(R.string.rates_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                else Text(quoteText(quote), style = MaterialTheme.typography.bodyMedium)
                row.exchange?.rate?.rateDate?.let {
                    Text(stringResource(R.string.rates_in_force_since, longDate(it.toString())), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton({ onRemove(row.code) }, Modifier.testTag("rate-remove-${row.code}")) { AppIcon("act_delete", stringResource(R.string.cur_remove, row.code)) }
        }
    }
}

/** DEC-200: the date and time of the last update, always in view. */
@Composable
private fun LastUpdate(lastFetch: Long?, refreshing: Boolean, onRefresh: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val updated = lastFetch?.let {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale).format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
    }
    AppCard(Modifier.fillMaxWidth().testTag("rates-updated")) {
        Text(stringResource(R.string.rates_last_update), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(updated ?: stringResource(R.string.rates_never), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("rates-updated-at"))
        Text(stringResource(R.string.rates_refresh_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SecondaryButton(stringResource(if (refreshing) R.string.rates_refreshing else R.string.rates_refresh), onRefresh, Modifier.fillMaxWidth().testTag("rates-refresh"), icon = "act_sync", enabled = !refreshing)
    }
}

/** The currencies wired: every change asks first (SRC L60) and waits for the server (BR-XCT-009). */
@Composable
fun RatesRoute(model: RatesViewModel = viewModel()) {
    val spanish = LocalDisplay.current.language == "es"
    val rows by remember(spanish) { model.rows(spanish) }.collectAsState()
    val notice = LocalNotice.current
    val lastFetch by model.lastFetch.collectAsState()
    val refreshing by model.refreshing.collectAsState()
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var newLocal by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    // The text of what the server is doing; cancelling stops waiting for it.
    var waiting by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun change(text: Int, code: String, action: Action, start: ((CurrencyChange) -> Unit) -> Job) {
        waiting = text to code
        job = start { change ->
            waiting = null
            val user = usedBy(change)
            if (user != null) notice.show(user.first, true, listOf(user.second)) else notice.show(ActionMessages.of(action, change), change != CurrencyChange.Done)
        }
    }
    val list = rows ?: return
    val local = list.firstOrNull { it.exchange == null }?.code.orEmpty()
    RatesScreen(list, lastFetch = lastFetch, refreshing = refreshing, actions = RatesActions(
        onRefresh = {
            model.refresh { r ->
                when (r) {
                    RatesRefresh.FRESH -> notice.show(R.string.rates_refreshed, false)
                    RatesRefresh.STALE -> notice.show(R.string.rates_provider_down, true)
                    RatesRefresh.OFFLINE -> notice.show(R.string.rates_offline, true)
                }
            }
        },
        onChangeLocal = { picking = LOCAL }, onAdd = { picking = ADD }, onRemove = { removing = it },
    ))
    when (picking) {
        LOCAL -> CurrencyPickerSheet(local, onPick = { picking = null; if (it != local) newLocal = it }, onDismiss = { picking = null }, tag = "rates-local-list")
        ADD -> CurrencyPickerSheet("", onPick = { picking = null }, onDismiss = { picking = null }, tag = "rates-add-list")
    }
    newLocal?.let { code ->
        ConfirmDialog(stringResource(R.string.cur_local_confirm, code), stringResource(R.string.cur_local_body), stringResource(R.string.cur_change_local), stringResource(R.string.action_cancel),
            onConfirm = { newLocal = null; change(R.string.cur_changing, code, Action.LOCAL_CURRENCY_CHANGED) { model.makeLocal(code, it) } }, onDismiss = { newLocal = null })
    }
    removing?.let { code ->
        ConfirmDialog(stringResource(R.string.cur_remove_confirm, code), stringResource(R.string.cur_remove_body), stringResource(R.string.action_remove), stringResource(R.string.action_cancel),
            onConfirm = { removing = null; change(R.string.cur_removing, code, Action.CURRENCY_REMOVED) { model.remove(code, it) } }, onDismiss = { removing = null }, destructive = true)
    }
    waiting?.let { (text, code) -> WaitDialog(stringResource(text, code)) { job?.cancel(); waiting = null } }
}

/** AC-CUR-002-03: a refusal names what uses the currency, when its name is known. */
private fun usedBy(change: CurrencyChange): Pair<Int, String>? {
    val refused = change as? CurrencyChange.Refused ?: return null
    val text = when (refused.reason) {
        "account" -> R.string.cur_used_by_account
        "planned_payment" -> R.string.cur_used_by_planned
        "budget" -> R.string.cur_used_by_budget
        "goal" -> R.string.cur_used_by_goal
        else -> return null
    }
    return refused.usedBy?.let { text to it }
}

private const val LOCAL = "local"
private const val ADD = "add"
