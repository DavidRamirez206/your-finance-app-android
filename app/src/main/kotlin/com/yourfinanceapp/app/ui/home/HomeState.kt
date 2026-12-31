package com.yourfinanceapp.app.ui.home

import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.time.PeriodOption

/** What the home shows (FR-HOM-001 to FR-HOM-014), already computed; the screen only draws it. */
data class HomeState(
    val loading: Boolean = true,
    val gauges: List<Gauge> = emptyList(),
    /** FR-STA-027: the advice for the user, the most pressing first; the home shows that one. */
    val advice: List<com.yourfinanceapp.rules.statistics.Advice> = emptyList(),
    /** FR-HOM-016: the first steps already taken; null when there is nothing left to guide. */
    val steps: Set<com.yourfinanceapp.app.home.domain.FirstStep>? = null,
    /** The 1 to 3 accounts of the accounts card (BR-HOM-001); empty when the user has none. */
    val accounts: List<AccountEntity> = emptyList(),
    /** Every own account, for choosing the ones shown (FR-HOM-008). */
    val ownAccounts: List<AccountEntity> = emptyList(),
    val cards: List<HomeCard> = emptyList(),
    /** Cards of the catalog that are not on the home yet (FR-HOM-004). */
    val addable: List<CardKind> = emptyList(),
    /** DEC-168: net worth and available money now, in local currency; null while unknown. */
    val netWorthMinor: Long? = null,
    val availableMinor: Long? = null,
    /** BR-CUR-008: the currencies both leave out for lack of a rate. */
    val missing: List<String> = emptyList(),
    /** What the pockets of each account hold (BR-ACC-032). */
    val pocketed: Map<String, Long> = emptyMap(),
    /** DEC-185: the latest transactions, a fixed card always on the home. */
    val latest: List<TransactionRow> = emptyList(),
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

    /** A statistics card with what it shows, as in the statistics area (DEC-168). */
    data class Statistic(override val kind: CardKind, override val period: PeriodOption?, val content: com.yourfinanceapp.app.ui.statistics.StatContent? = null) : HomeCard
}

data class Slice(val name: String?, val icon: String?, val amountMinor: Long)

/** An amount and its currency. */
data class AmountIn(val minor: Long, val currency: String)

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
    /** When it happened (BR-TRX-030). */
    val recordedAt: Long,
    val zone: String,
    /** BR-TRX-027: the amount as the user typed it, in another currency than the account's. */
    val original: AmountIn? = null,
    /** What a transfer between currencies moved in the other account. */
    val other: AmountIn? = null,
    /** FR-CUR-006: what it is worth in the local currency, when no other amount of the line is in it. */
    val worth: AmountIn? = null,
    /** In the list of one account, whether a transfer entered it; null anywhere else. */
    val entered: Boolean? = null,
    /** Of a movement of a debt: which one it is and with whom. */
    val debt: DebtSide? = null,
    /** BR-TRX-031: `refund` or `cashback` when it is money of an expense that came back. */
    val back: String? = null,
    /** BR-ACC-046: late interest of a credit card, in the category of all the interest. */
    val lateInterest: Boolean = false,
)

/** A movement of a debt, money [lent] by the user or borrowed, with [person]. */
data class DebtSide(val lent: Boolean, val person: String)

data class UpcomingRow(val id: String, val name: String, val type: String, val dueDate: String, val amountMinor: Long, val currency: String, val icon: String?, val overdue: Boolean = false)
