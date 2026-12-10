package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.Composable
import com.yourfinanceapp.app.ui.home.HomeRoute

/** The screen of each route; the ones not built yet show what will be there. */
@Composable
fun AppScreen(route: Route) {
    when (route) {
        Route.Home -> HomeRoute()
        Route.Records -> com.yourfinanceapp.app.ui.transactions.HistoryRoute()
        is Route.AccountHistory -> com.yourfinanceapp.app.ui.transactions.HistoryRoute(route.accountId)
        Route.Accounts -> com.yourfinanceapp.app.ui.accounts.AccountsRoute()
        is Route.AccountDetail -> com.yourfinanceapp.app.ui.accounts.AccountDetailRoute(route.accountId)
        is Route.EditAccount -> com.yourfinanceapp.app.ui.accounts.EditAccountRoute(route.accountId)
        is Route.NewTransaction -> com.yourfinanceapp.app.ui.transactions.NewTransactionRoute(route.accountId)
        else -> PlannedScreen(route)
    }
}
