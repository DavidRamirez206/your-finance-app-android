package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.Composable
import com.yourfinanceapp.app.ui.home.HomeRoute

/** The screen of each route; the ones not built yet show what will be there. [onHome] once the home shows its data, [onHomeStill] once its figures are in their places. */
@Composable
fun AppScreen(route: Route, onHome: () -> Unit = {}, onHomeStill: () -> Unit = {}) {
    when (route) {
        Route.Home -> HomeRoute(onHome, onHomeStill)
        Route.Settings -> com.yourfinanceapp.app.ui.settings.SettingsRoute()
        Route.Categories -> com.yourfinanceapp.app.ui.catalog.CategoriesRoute()
        is Route.CategoryDetail -> com.yourfinanceapp.app.ui.catalog.CategoryDetailRoute(route.categoryId)
        is Route.EditCategory -> com.yourfinanceapp.app.ui.catalog.EditCategoryRoute(route.categoryId, route.parentId, route.type)
        Route.Tags -> com.yourfinanceapp.app.ui.catalog.TagsRoute()
        Route.People -> com.yourfinanceapp.app.ui.catalog.PeopleRoute()
        Route.PlannedPayments -> com.yourfinanceapp.app.ui.planned.PlannedListRoute()
        is Route.PlannedDetail -> com.yourfinanceapp.app.ui.planned.PlannedDetailRoute(route.planId, route.occurrenceId, route.skip)
        is Route.EditPlanned -> com.yourfinanceapp.app.ui.planned.EditPlannedRoute(route.planId)
        Route.Debts -> com.yourfinanceapp.app.ui.debts.DebtsRoute()
        is Route.DebtDetail -> com.yourfinanceapp.app.ui.debts.DebtDetailRoute(route.debtId)
        is Route.NewDebt -> com.yourfinanceapp.app.ui.debts.NewDebtRoute(route.kind)
        Route.BorrowChoice -> com.yourfinanceapp.app.ui.debts.BorrowChoiceRoute()
        is Route.EditTransaction -> com.yourfinanceapp.app.ui.transactions.NewTransactionRoute(null, editId = route.transactionId)
        Route.NewBankLoan -> com.yourfinanceapp.app.ui.debts.NewBankLoanRoute()
        Route.PendingChanges -> com.yourfinanceapp.app.ui.sync.PendingChangesRoute()
        Route.Notifications -> com.yourfinanceapp.app.ui.notifications.NotificationsRoute()
        Route.NotificationSettings -> com.yourfinanceapp.app.ui.notifications.NotificationSettingsRoute()
        Route.SecuritySettings -> com.yourfinanceapp.app.ui.settings.SecuritySettingsRoute()
        Route.AdvancedSettings -> com.yourfinanceapp.app.ui.settings.AdvancedSettingsRoute()
        Route.AppearanceSettings -> com.yourfinanceapp.app.ui.settings.AppearanceSettingsRoute()
        Route.Rates -> com.yourfinanceapp.app.ui.settings.RatesRoute()
        Route.Warranties -> com.yourfinanceapp.app.ui.warranties.WarrantiesRoute()
        Route.ShoppingLists -> com.yourfinanceapp.app.ui.shopping.ShoppingListsRoute()
        is Route.ShoppingListDetail -> com.yourfinanceapp.app.ui.shopping.ShoppingListRoute(route.listId)
        Route.About -> com.yourfinanceapp.app.ui.settings.AboutRoute()
        is Route.Legal -> com.yourfinanceapp.app.ui.settings.LegalRoute(route.document)
        Route.Profile -> com.yourfinanceapp.app.ui.settings.ProfileRoute()
        Route.Learn -> com.yourfinanceapp.app.ui.learn.LearnRoute()
        Route.Privacy -> com.yourfinanceapp.app.ui.settings.PrivacyRoute()
        is Route.Statistics -> com.yourfinanceapp.app.ui.statistics.StatisticsRoute(route.section)
        Route.Budgets -> com.yourfinanceapp.app.ui.planning.BudgetsRoute()
        is Route.EditBudget -> com.yourfinanceapp.app.ui.planning.EditBudgetRoute(route.budgetId)
        Route.Goals -> com.yourfinanceapp.app.ui.planning.GoalsRoute()
        is Route.EditGoal -> com.yourfinanceapp.app.ui.planning.EditGoalRoute(route.goalId)
        Route.Challenges -> com.yourfinanceapp.app.ui.planning.ChallengesRoute()
        Route.GroupSharing -> com.yourfinanceapp.app.ui.social.FriendsRoute()
        is Route.SharedPeople -> com.yourfinanceapp.app.ui.sharing.PeopleRoute(route.kind, route.thingId)
        is Route.GroupDetail -> com.yourfinanceapp.app.ui.groups.GroupRoute(route.groupId)
        is Route.EditGroupBudget -> com.yourfinanceapp.app.ui.groups.EditGroupBudgetRoute(route.groupId, route.budgetId)
        is Route.UserProfile -> com.yourfinanceapp.app.ui.social.UserProfileRoute(route.userId)
        Route.Records -> com.yourfinanceapp.app.ui.transactions.HistoryRoute()
        is Route.AccountHistory -> com.yourfinanceapp.app.ui.transactions.HistoryRoute(route.accountId)
        is Route.WeekHistory -> com.yourfinanceapp.app.ui.transactions.HistoryRoute(week = java.time.LocalDate.parse(route.monday))
        Route.Accounts -> com.yourfinanceapp.app.ui.accounts.AccountsRoute()
        is Route.AccountDetail -> com.yourfinanceapp.app.ui.accounts.AccountDetailRoute(route.accountId)
        is Route.Card -> com.yourfinanceapp.app.ui.accounts.CardRoute(route.cardId)
        is Route.CardPurchases -> com.yourfinanceapp.app.ui.accounts.CardPurchasesRoute(route.accountId)
        is Route.EditAccount -> com.yourfinanceapp.app.ui.accounts.EditAccountRoute(route.accountId, route.type)
        is Route.NewTransaction -> com.yourfinanceapp.app.ui.transactions.NewTransactionRoute(route.accountId, route.type, amountMinor = route.amountMinor,
            currency = route.currency, note = route.note, repeatId = route.repeatId, list = route.listId?.let { com.yourfinanceapp.app.ui.transactions.RecordedList(it, route.itemIds) })
        else -> PlannedScreen(route)
    }
}
