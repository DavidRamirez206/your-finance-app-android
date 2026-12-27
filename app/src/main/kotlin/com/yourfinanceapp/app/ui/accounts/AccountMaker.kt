package com.yourfinanceapp.app.ui.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.rules.ledger.AccountType
import kotlinx.coroutines.delay

/** What reading the accounts again may take after coming back, in milliseconds. */
private const val READ_TIME = 3_000L

/**
 * Opens the form of a new account, of a given type when only that one serves, from a screen that needs it. Back in
 * that screen, [onCreated] gets the account created, so the user goes on without looking for it (FR-DBT-003).
 */
@Composable
fun rememberAccountMaker(accounts: List<AccountOption>, loaded: Boolean, onCreated: (String) -> Unit): (AccountType?) -> Unit {
    val navigator = LocalNavigator.current
    val created by rememberUpdatedState(onCreated)
    // The accounts there were when the user left to create one; null when nothing is being created.
    var before by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // Asked for before the accounts were read: the ones that arrive first are the ones there were, none of them new.
    var early by remember { mutableStateOf(false) }
    LaunchedEffect(accounts, loaded) {
        if (!loaded) return@LaunchedEffect
        if (early) {
            early = false
            before = accounts.map { it.id }
            return@LaunchedEffect
        }
        val known = before ?: return@LaunchedEffect
        accounts.singleOrNull { it.id !in known }?.let { before = null; created(it.id) }
    }
    // Back without a new account: once there was time to read it, one that arrives later was not asked for here.
    LaunchedEffect(Unit) {
        if (before != null) {
            delay(READ_TIME)
            before = null
        }
    }
    return { type -> if (loaded) before = accounts.map { it.id } else early = true; navigator.open(Route.EditAccount(type = type?.code)) }
}
