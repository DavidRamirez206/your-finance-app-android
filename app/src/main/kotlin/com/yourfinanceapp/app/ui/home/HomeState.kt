package com.yourfinanceapp.app.ui.home

import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.time.PeriodOption

/** What the home shows (FR-HOM-001 to FR-HOM-014), already computed; the screen only draws it. */
data class HomeState(
    val loading: Boolean = true,
    val gauges: List<Gauge> = emptyList(),
    /** The 1 to 3 accounts of the accounts card (BR-HOM-001); empty when the user has none. */
    val accounts: List<AccountEntity> = emptyList(),
    /** Every own account, for choosing the ones shown (FR-HOM-008). */
    val ownAccounts: List<AccountEntity> = emptyList(),
    val cards: List<HomeCard> = emptyList(),
    /** Cards of the catalog that are not on the home yet (FR-HOM-004). */
    val addable: List<CardKind> = emptyList(),
    val budgets: List<BudgetRow> = emptyList(),
    val goals: List<GoalRow> = emptyList(),
)

/** A movable card and what it shows. */
sealed interface HomeCard {
    val kind: CardKind
    val period: PeriodOption?

    /** FR-HOM-009: expenses by top-level category, largest first, in local currency. */
    data class Spending(override val period: PeriodOption?, val slices: List<Slice>) : HomeCard {
        override val kind = CardKind.SPENDING_BREAKDOWN
    }

    /** FR-HOM-010: the 5 newest transactions. */
    data class Latest(val rows: List<TransactionRow>) : HomeCard {
        override val kind = CardKind.LATEST_TRANSACTIONS
        override val period: PeriodOption? = null
    }

    /** FR-HOM-011: pending planned payments from today to the end of the period. */
    data class Upcoming(override val period: PeriodOption?, val rows: List<UpcomingRow>) : HomeCard {
        override val kind = CardKind.UPCOMING_PLANNED_PAYMENTS
    }

    /** A statistics card shown in full in its statistics section until the statistics screens are built. */
    data class Statistic(override val kind: CardKind, override val period: PeriodOption?) : HomeCard
}

data class Slice(val name: String?, val icon: String?, val amountMinor: Long)

/** A transaction as a list shows it; [category] is null for transfers and debt movements. */
data class TransactionRow(
    val id: String,
    val type: String,
    val category: String?,
    val icon: String?,
    val account: String?,
    val toAccount: String?,
    val amountMinor: Long,
    val currency: String,
    val note: String?,
    val recordedAt: Long,
    val zone: String,
)

data class UpcomingRow(val id: String, val name: String, val type: String, val dueDate: String, val amountMinor: Long, val currency: String, val icon: String?)

data class BudgetRow(val id: String, val name: String, val amountMinor: Long, val spentMinor: Long, val currency: String, val exceeded: Boolean)

data class GoalRow(val id: String, val name: String, val icon: String, val color: String, val targetMinor: Long, val savedMinor: Long, val currency: String, val desiredDate: String)
