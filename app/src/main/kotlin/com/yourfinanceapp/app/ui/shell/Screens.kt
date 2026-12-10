package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.Composable
import com.yourfinanceapp.app.ui.home.HomeRoute

/** The screen of each route; the ones not built yet show what will be there. */
@Composable
fun AppScreen(route: Route) {
    when (route) {
        Route.Home -> HomeRoute()
        is Route.NewTransaction -> com.yourfinanceapp.app.ui.transactions.NewTransactionRoute(route.accountId)
        else -> PlannedScreen(route)
    }
}
