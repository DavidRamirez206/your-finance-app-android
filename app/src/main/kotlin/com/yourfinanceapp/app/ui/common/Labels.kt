package com.yourfinanceapp.app.ui.common

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.statistics.GaugeKind
import com.yourfinanceapp.rules.time.PeriodOption

/** The words of each value the rules define, one text per value in every language. */
object Labels {
    @StringRes fun card(kind: CardKind): Int = when (kind) {
        CardKind.SPENDING_BREAKDOWN -> R.string.card_spending_breakdown
        CardKind.LATEST_TRANSACTIONS -> R.string.card_latest_transactions
        CardKind.UPCOMING_PLANNED_PAYMENTS -> R.string.card_upcoming_planned_payments
        CardKind.BALANCE_TREND -> R.string.card_balance_trend
        CardKind.BALANCE_BY_ACCOUNT -> R.string.card_balance_by_account
        CardKind.BALANCE_BY_CURRENCY -> R.string.card_balance_by_currency
        CardKind.PLANNED_BY_CATEGORY -> R.string.card_planned_by_category
        CardKind.PLANNED_TIMELINE -> R.string.card_planned_timeline
        CardKind.BALANCE_FORECAST -> R.string.card_balance_forecast
        CardKind.CASH_FLOW -> R.string.card_cash_flow
        CardKind.INCOME_BY_SOURCE -> R.string.card_income_by_source
        CardKind.CASH_FLOW_TREND -> R.string.card_cash_flow_trend
        CardKind.PERIOD_COMPARISON -> R.string.card_period_comparison
        CardKind.SPENDING_BY_CATEGORY -> R.string.card_spending_by_category
        CardKind.SPENDING_BY_NATURE -> R.string.card_spending_by_nature
        CardKind.SMALL_EXPENSES -> R.string.card_small_expenses
        CardKind.CREDIT_UTILIZATION -> R.string.card_credit_utilization
        CardKind.UTILIZATION_BY_CARD -> R.string.card_utilization_by_card
        CardKind.DEBT_TO_INCOME -> R.string.card_debt_to_income
        CardKind.RECURRING_DEBT_PAYMENTS -> R.string.card_recurring_debt_payments
        CardKind.MONEY_FLOW -> R.string.card_money_flow
        CardKind.INCOME_EXPENSE_LEDGER -> R.string.card_income_expense_ledger
        CardKind.ASSETS -> R.string.card_assets
    }

    @StringRes fun period(option: PeriodOption): Int = when (option) {
        PeriodOption.TODAY -> R.string.period_today
        PeriodOption.THIS_WEEK -> R.string.period_this_week
        PeriodOption.THIS_MONTH -> R.string.period_this_month
        PeriodOption.LAST_MONTH -> R.string.period_last_month
        PeriodOption.THIS_YEAR -> R.string.period_this_year
        PeriodOption.LAST_7_DAYS -> R.string.period_last_7_days
        PeriodOption.LAST_30_DAYS -> R.string.period_last_30_days
        PeriodOption.LAST_12_WEEKS -> R.string.period_last_12_weeks
        PeriodOption.LAST_6_MONTHS -> R.string.period_last_6_months
        PeriodOption.LAST_1_YEAR -> R.string.period_last_1_year
        PeriodOption.LAST_5_YEARS -> R.string.period_last_5_years
        PeriodOption.NEXT_7_DAYS -> R.string.period_next_7_days
        PeriodOption.NEXT_30_DAYS -> R.string.period_next_30_days
        PeriodOption.REST_OF_MONTH -> R.string.period_rest_of_month
        PeriodOption.NEXT_MONTH -> R.string.period_next_month
    }

    @StringRes fun gauge(kind: GaugeKind): Int = when (kind) {
        GaugeKind.BALANCE -> R.string.gauge_balance
        GaugeKind.CASH_FLOW -> R.string.gauge_cash_flow
        GaugeKind.OUTLOOK -> R.string.gauge_outlook
        GaugeKind.EXPENSES -> R.string.gauge_expenses
        GaugeKind.CREDIT -> R.string.gauge_credit
        GaugeKind.RECEIVABLES -> R.string.gauge_receivables
        GaugeKind.PAYABLES -> R.string.gauge_payables
    }

    @StringRes fun accountType(type: AccountType): Int = when (type) {
        AccountType.GENERAL -> R.string.acc_type_general
        AccountType.CASH -> R.string.acc_type_cash
        AccountType.CHECKING -> R.string.acc_type_checking
        AccountType.CREDIT_CARD -> R.string.acc_type_credit_card
        AccountType.SAVINGS -> R.string.acc_type_savings
        AccountType.BONUS -> R.string.acc_type_bonus
        AccountType.INSURANCE -> R.string.acc_type_insurance
        AccountType.INVESTMENT -> R.string.acc_type_investment
        AccountType.LOAN -> R.string.acc_type_loan
        AccountType.MORTGAGE -> R.string.acc_type_mortgage
    }

    /** What each type of account is for, in plain words, with what it can do in the app. */
    @StringRes fun accountTypeMeaning(type: AccountType): Int = when (type) {
        AccountType.GENERAL -> R.string.acc_about_general
        AccountType.CASH -> R.string.acc_about_cash
        AccountType.CHECKING -> R.string.acc_about_checking
        AccountType.CREDIT_CARD -> R.string.acc_about_credit_card
        AccountType.SAVINGS -> R.string.acc_about_savings
        AccountType.BONUS -> R.string.acc_about_bonus
        AccountType.INSURANCE -> R.string.acc_about_insurance
        AccountType.INVESTMENT -> R.string.acc_about_investment
        AccountType.LOAN -> R.string.acc_about_loan
        AccountType.MORTGAGE -> R.string.acc_about_mortgage
    }

    /** The icon key of an account type (ADR-0021). */
    fun accountIcon(type: String): String = "acc_type_$type"
}
