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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One of the user's currencies and its rate against the local one (DEC-179); [rateDate] is the day of the rate. */
data class RateRow(val code: String, val name: String, val isLocal: Boolean, val unitInLocalMinor: Long?, val rateDate: LocalDate?)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RatesViewModel @Inject constructor(private val db: AppDatabase, private val refresher: CurrencyRefresher) : ViewModel() {
    private val rates = DeviceRates(db)
    val local: StateFlow<String?> = db.currencies().observeOwned().mapLatest { list -> list.firstOrNull { it.isLocal }?.code }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rows(spanish: Boolean): StateFlow<List<RateRow>?> = db.currencies().observeOwned().combine(db.currencies().observeLastFetch()) { list, _ -> list }.mapLatest { list ->
        val local = list.firstOrNull { it.isLocal }?.code
        list.sortedWith(compareByDescending<com.yourfinanceapp.app.core.db.CurrencyEntity> { it.isLocal }.thenBy { it.code }).map { c ->
            val rate = local?.let { rates.rate(c.code, it, LocalDate.now()) }
            RateRow(c.code, if (spanish) c.nameEs else c.nameEn, c.isLocal, rate?.let { com.yourfinanceapp.rules.currency.Conversion.convert(100, it.rate) }, rate?.rateDate)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** DEC-200: when the stored rates were last fetched. */
    val lastFetch: StateFlow<Long?> = db.currencies().observeLastFetch().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _refreshing = kotlinx.coroutines.flow.MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** DEC-200: the latest rates, from the provider when old; the stored ones keep being used otherwise. */
    fun refresh(done: (com.yourfinanceapp.app.currencies.domain.RatesRefresh) -> Unit) = viewModelScope.launch {
        _refreshing.value = true
        try { done(refresher.refreshFromProvider()) } finally { _refreshing.value = false }
    }
}

/** DEC-179: the rate of each of the user's currencies against the local one, and the day it is from. */
@Composable
fun RatesScreen(rows: List<RateRow>, local: String?, onRefresh: () -> Unit, lastFetch: Long? = null, refreshing: Boolean = false) {
    val display = LocalDisplay.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("rates"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.rates_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // DEC-200: the date and time of the last update, always in view.
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        val updated = lastFetch?.let {
            java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT).withLocale(locale)
                .format(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()))
        }
        AppCard(Modifier.fillMaxWidth().testTag("rates-updated")) {
            Text(stringResource(R.string.rates_last_update), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(updated ?: stringResource(R.string.rates_never), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("rates-updated-at"))
            Text(stringResource(R.string.rates_refresh_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(stringResource(if (refreshing) R.string.rates_refreshing else R.string.rates_refresh), onRefresh, Modifier.fillMaxWidth().testTag("rates-refresh"), icon = "act_sync", enabled = !refreshing)
        }
        rows.forEach { r ->
            AppCard(Modifier.fillMaxWidth().testTag("rate-${r.code}")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(r.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        when {
                            r.isLocal -> Text(stringResource(R.string.rates_local), style = MaterialTheme.typography.bodyMedium)
                            r.unitInLocalMinor == null -> Text(stringResource(R.string.rates_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                            else -> {
                                Text("1 ${r.code} = ${display.format.format(r.unitInLocalMinor)} ${local.orEmpty()}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                r.rateDate?.let { Text(stringResource(R.string.rates_in_force_since, com.yourfinanceapp.app.ui.home.longDate(it.toString())), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
fun RatesRoute(model: RatesViewModel = viewModel()) {
    val spanish = LocalDisplay.current.language == "es"
    val rows by androidx.compose.runtime.remember(spanish) { model.rows(spanish) }.collectAsState()
    val local by model.local.collectAsState()
    val notice = LocalNotice.current
    val lastFetch by model.lastFetch.collectAsState()
    val refreshing by model.refreshing.collectAsState()
    RatesScreen(rows ?: return, local, lastFetch = lastFetch, refreshing = refreshing, onRefresh = {
        model.refresh { r ->
            when (r) {
                com.yourfinanceapp.app.currencies.domain.RatesRefresh.FRESH -> notice.show(R.string.rates_refreshed, false)
                com.yourfinanceapp.app.currencies.domain.RatesRefresh.STALE -> notice.show(R.string.rates_provider_down, true)
                com.yourfinanceapp.app.currencies.domain.RatesRefresh.OFFLINE -> notice.show(R.string.rates_offline, true)
            }
        }
    })
}
