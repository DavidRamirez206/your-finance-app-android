package com.yourfinanceapp.app.ui.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.Navigator
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.rules.ledger.AccountType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** FR-DBT-003: an account created from the screen that needed it is handed over to it, and no other one is. */
@RunWith(RobolectricTestRunner::class)
class AccountMakerTest {
    @get:Rule
    val compose = createComposeRule()

    private var accounts by mutableStateOf(listOf(option("a")))
    private var loaded by mutableStateOf(true)
    private val opened = mutableListOf<Route>()
    private val created = mutableListOf<String>()
    private lateinit var make: (AccountType?) -> Unit

    private fun option(id: String) = AccountOption(id, id, AccountType.CASH, "COP", "#000000", 0)

    /** The screen as it is, and as it comes back once the form of the account is left. */
    private fun screen() = StateRestorationTester(compose).also { tester ->
        tester.setContent {
            CompositionLocalProvider(LocalNavigator provides object : Navigator { override fun open(route: Route) { opened += route }; override fun back() = Unit }) {
                make = rememberAccountMaker(accounts, loaded) { created += it }
            }
        }
    }

    @Test
    fun `AC-DBT-003-05 back from the form, the account created there is handed over once`() {
        val tester = screen()
        compose.runOnIdle { make(AccountType.CREDIT_CARD) }
        assertEquals(listOf<Route>(Route.EditAccount(type = "credit_card")), opened)
        tester.emulateSavedInstanceStateRestore()
        accounts = accounts + option("b")
        compose.waitForIdle()
        accounts = accounts + option("c")
        compose.waitForIdle()
        assertEquals(listOf("b"), created)
    }

    @Test
    fun `FR-DBT-003 leaving the form without an account, one that arrives later is not taken`() {
        val tester = screen()
        compose.runOnIdle { make(null) }
        assertEquals(listOf<Route>(Route.EditAccount()), opened)
        tester.emulateSavedInstanceStateRestore()
        compose.mainClock.advanceTimeBy(3_500)
        compose.waitForIdle()
        accounts = accounts + option("b")
        compose.waitForIdle()
        assertEquals(emptyList<String>(), created)
    }

    @Test
    fun `AC-DBT-003-05 the accounts there were are not taken for the new one while they are being read`() {
        accounts = emptyList()
        loaded = false
        screen()
        compose.runOnIdle { make(AccountType.CREDIT_CARD) }
        accounts = listOf(option("a"))
        loaded = true
        compose.waitForIdle()
        assertEquals(emptyList<String>(), created)
        accounts = accounts + option("b")
        compose.waitForIdle()
        assertEquals(listOf("b"), created)
    }
}
