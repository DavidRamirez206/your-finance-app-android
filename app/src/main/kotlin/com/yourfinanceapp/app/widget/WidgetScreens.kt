package com.yourfinanceapp.app.widget

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection

/** The screens a widget opens (FR-HOM-015), by the text it sends. */
object WidgetScreens {
    const val FLOW = "cash_flow"
    const val BUDGETS = "budgets"
    const val GOALS = "goals"
    const val PAYMENTS = "payments"
    const val NEW_PAYMENT = "new_payment"
    private const val PAYMENT = "payment:"

    fun payment(id: String) = PAYMENT + id

    /** Null for a text no widget sends; a payment that is gone opens the list. */
    suspend fun route(db: AppDatabase, screen: String): Route? = when (screen) {
        FLOW -> Route.Statistics(StatisticsSection.CASH_FLOW)
        BUDGETS -> Route.Budgets
        GOALS -> Route.Goals
        PAYMENTS -> Route.PlannedPayments
        NEW_PAYMENT -> Route.EditPlanned()
        else -> if (!screen.startsWith(PAYMENT)) null else screen.removePrefix(PAYMENT).let { id ->
            if (db.plans().payment(id) == null) Route.PlannedPayments else Route.PlannedDetail(id)
        }
    }
}
