package com.yourfinanceapp.app.ui.shell

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R

/** An option of the side menu (UI-XCT-003) with its icon key and, for Statistics, its sections. */
data class MenuEntry(val route: Route, val icon: String, @StringRes val label: Int, val children: List<MenuEntry> = emptyList())

/** UI-XCT-003, SRC L180-L195, L229, L262-L270: the side menu in the client's order. */
val MENU: List<MenuEntry> = listOf(
    MenuEntry(Route.Home, "nav_home", R.string.menu_home),
    MenuEntry(Route.Accounts, "nav_accounts", R.string.menu_accounts),
    MenuEntry(Route.Debts, "nav_debts", R.string.menu_debts),
    MenuEntry(Route.Records, "nav_records", R.string.menu_records),
    MenuEntry(
        Route.Statistics(StatisticsSection.BALANCE), "nav_statistics", R.string.menu_statistics,
        listOf(
            MenuEntry(Route.Statistics(StatisticsSection.GAUGES), "nav_statistics", R.string.menu_gauges),
            MenuEntry(Route.Statistics(StatisticsSection.ADVICE), "act_info", R.string.menu_advice),
            MenuEntry(Route.Statistics(StatisticsSection.BALANCE), "nav_balance", R.string.menu_balance),
            MenuEntry(Route.Statistics(StatisticsSection.OUTLOOK), "nav_outlook", R.string.menu_outlook),
            MenuEntry(Route.Statistics(StatisticsSection.CASH_FLOW), "nav_cash_flow", R.string.menu_cash_flow),
            MenuEntry(Route.Statistics(StatisticsSection.SPENDING), "nav_spending", R.string.menu_spending),
            MenuEntry(Route.Statistics(StatisticsSection.CREDIT), "nav_credit", R.string.menu_credit),
            MenuEntry(Route.Statistics(StatisticsSection.REPORTS), "nav_reports", R.string.menu_reports),
            MenuEntry(Route.Statistics(StatisticsSection.ASSETS), "nav_assets", R.string.menu_assets),
        ),
    ),
    MenuEntry(Route.PlannedPayments, "nav_planned_payments", R.string.menu_planned_payments),
    MenuEntry(Route.Budgets, "nav_budgets", R.string.menu_budgets),
    MenuEntry(Route.Goals, "nav_goals", R.string.menu_goals),
    MenuEntry(Route.ShoppingLists, "nav_shopping_lists", R.string.menu_shopping_lists),
    MenuEntry(Route.Warranties, "nav_warranties", R.string.menu_warranties),
    MenuEntry(Route.GroupSharing, "nav_group_sharing", R.string.menu_group_sharing),
    MenuEntry(Route.Learn, "act_help", R.string.menu_learn),
)

/** DEC-214: the menu of this build; without social features, no friends entry. */
fun menu(social: Boolean = com.yourfinanceapp.app.core.Features.social): List<MenuEntry> = if (social) MENU else MENU.filter { it.route != Route.GroupSharing }

/** The last option, after the switches. */
val MENU_SETTINGS = MenuEntry(Route.Settings, "nav_settings", R.string.menu_settings)

/** The title of each screen in the toolbar. */
fun titleOf(route: Route): Int = when (route) {
    is Route.Statistics -> R.string.menu_statistics
    Route.Notifications -> R.string.menu_notifications
    is Route.NewTransaction -> R.string.trx_new_title
    is Route.EditAccount -> if (route.accountId != null) R.string.acc_edit_title else if (route.type == "credit_card") R.string.acc_new_card_title else R.string.acc_new_title
    is Route.AccountDetail -> R.string.acc_detail_title
    is Route.Card -> R.string.method_debit_card
    is Route.CardPurchases -> R.string.acc_card_purchases_title
    is Route.ShoppingListDetail -> R.string.shp_detail_title
    is Route.AccountHistory, is Route.WeekHistory -> R.string.menu_records
    Route.Categories, is Route.CategoryDetail -> R.string.set_categories
    is Route.EditCategory -> if (route.categoryId == null) (if (route.parentId == null) R.string.cat_new_title else R.string.cat_new_subcategory) else R.string.cat_edit_title
    Route.Tags -> R.string.set_tags
    Route.People -> R.string.set_people
    is Route.PlannedDetail -> R.string.menu_planned_payments
    is Route.DebtDetail -> R.string.menu_debts
    is Route.NewDebt -> if (route.kind == "lent") R.string.dbt_i_lent else R.string.dbt_i_borrowed
    Route.BorrowChoice -> R.string.dbt_i_borrowed
    Route.NewBankLoan -> R.string.dbt_bank_loan_title
    Route.NotificationSettings -> R.string.not_settings_title
    Route.PendingChanges -> R.string.pending_title
    is Route.EditTransaction -> R.string.trx_edit_title
    Route.SecuritySettings -> R.string.set_security
    Route.AdvancedSettings -> R.string.set_advanced
    Route.AppearanceSettings -> R.string.set_appearance
    Route.Rates -> R.string.rates_title
    Route.About -> R.string.set_about
    is Route.Legal -> if (route.document == "privacy") R.string.legal_privacy else R.string.legal_terms
    Route.Profile -> R.string.set_profile
    Route.Privacy -> R.string.set_privacy
    is Route.EditBudget -> if (route.budgetId == null) R.string.bud_new_title else R.string.bud_edit_title
    is Route.EditGoal -> if (route.goalId == null) R.string.gol_new_title else R.string.gol_edit_title
    Route.Challenges -> R.string.chl_title
    is Route.SharedPeople -> R.string.ppl_screen
    is Route.GroupDetail -> R.string.grp_detail_title
    is Route.EditGroupBudget -> if (route.budgetId == null) R.string.bud_new_title else R.string.bud_edit_title
    is Route.UserProfile -> R.string.soc_profile_title
    is Route.EditPlanned -> if (route.planId == null) R.string.pln_new_title else R.string.pln_edit_title
    else -> (MENU + MENU_SETTINGS).first { it.route == route }.label
}

/** The icon of each screen, for its placeholder until the screen is built. */
fun iconOf(route: Route): String = when (route) {
    is Route.Statistics -> MENU.first { it.route is Route.Statistics }.children.first { it.route == route }.icon
    Route.Notifications -> "nav_notifications"
    is Route.NewTransaction -> "nav_records"
    is Route.EditAccount, is Route.AccountDetail, is Route.Card, is Route.CardPurchases -> "nav_accounts"
    is Route.ShoppingListDetail -> "nav_shopping_lists"
    is Route.AccountHistory, is Route.WeekHistory -> "nav_records"
    Route.Categories, is Route.CategoryDetail, is Route.EditCategory -> "cat_other_box"
    Route.Tags -> "act_tag"
    Route.People -> "nav_profile"
    is Route.PlannedDetail, is Route.EditPlanned -> "nav_planned_payments"
    is Route.DebtDetail, is Route.NewDebt, Route.BorrowChoice, Route.NewBankLoan -> "nav_debts"
    is Route.EditBudget -> "nav_budgets"
    is Route.EditGoal, Route.Challenges -> "nav_goals"
    is Route.UserProfile, is Route.SharedPeople, is Route.GroupDetail -> "nav_group_sharing"
    is Route.EditGroupBudget -> "nav_budgets"
    Route.NotificationSettings -> "nav_notifications"
    Route.PendingChanges -> "act_sync"
    is Route.EditTransaction -> "nav_records"
    Route.SecuritySettings, Route.AdvancedSettings, Route.AppearanceSettings, Route.Rates, Route.About, Route.Privacy, is Route.Legal -> "nav_settings"
    Route.Profile -> "nav_profile"
    else -> (MENU + MENU_SETTINGS).first { it.route == route }.icon
}
