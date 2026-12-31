package com.yourfinanceapp.app.transactions.domain

import com.yourfinanceapp.rules.ledger.HistoryPeriod
import com.yourfinanceapp.rules.time.CalendarUnit
import com.yourfinanceapp.rules.time.PeriodCalculator
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The history filters of the running app (BR-TRX-016): kept while the user goes elsewhere and back, and
 * gone when the app starts again, since one instance lives as long as the app's process. The account
 * filter set by opening the history from an account detail is removed on returning to that detail.
 * Every change is published at once, so the list follows without closing the filters (FR-TRX-022).
 */
class HistoryFilterState {
    private val state = MutableStateFlow(HistoryFilters())
    private var fromAccountDetail: String? = null
    private var beforeWeek: HistoryFilters? = null

    val filters: StateFlow<HistoryFilters> = state.asStateFlow()

    fun update(change: (HistoryFilters) -> HistoryFilters) = state.update(change)

    /** The history opened from the detail of [accountId]: filtered by that account. */
    fun openFromAccountDetail(accountId: String) {
        fromAccountDetail = accountId
        state.update { it.copy(accountIds = setOf(accountId)) }
    }

    /** FR-NOT-011: the week that starts on [monday], with everything that was recorded in it. */
    fun openWeek(monday: LocalDate, today: LocalDate) {
        if (beforeWeek == null) beforeWeek = state.value
        val current = PeriodCalculator().current(CalendarUnit.WEEK, today).start
        state.value = HistoryFilters(period = HistoryPeriod.Calendar(CalendarUnit.WEEK, ChronoUnit.WEEKS.between(current, monday).toInt()))
    }

    /** Out of that week, the filters the user had before. */
    fun leaveWeek() {
        state.value = beforeWeek ?: return
        beforeWeek = null
    }

    /** DEC-159: after signing out, nothing of the previous account's filters stays. */
    fun reset() {
        fromAccountDetail = null
        beforeWeek = null
        state.value = HistoryFilters()
    }

    /** Back on the account detail: the account filter it set is cleared; the other filters stay. */
    fun returnToAccountDetail() {
        val accountId = fromAccountDetail ?: return
        fromAccountDetail = null
        state.update { it.copy(accountIds = it.accountIds - accountId) }
    }
}
