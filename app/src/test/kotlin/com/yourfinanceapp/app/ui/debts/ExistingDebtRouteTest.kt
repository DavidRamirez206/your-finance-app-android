package com.yourfinanceapp.app.ui.debts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** A debt that was owed before the user recorded it (FR-DBT-019). */
class ExistingDebtRouteTest : RouteTest() {
    @Test
    fun `AC-DBT-019-01 it is recorded without moving the account, and deleted from its detail`() {
        me()
        val wallet = account("Wallet", balance = 5_000_00)
        val luis = runBlocking { ok(people.create("Luis", "Mora")) }
        var opened by mutableStateOf<String?>(null)
        show { opened?.let { DebtDetailRoute(it) } ?: NewDebtRoute("lent") }
        tap("debt-person")
        tap("debt-people-$luis")
        tap("debt-existed")
        assertEquals(false, exists("debt-note"))
        tap("debt-account")
        tap("debt-accounts-$wallet")
        amount("debt-amount", "10000")
        tap("debt-save")
        confirm(R.string.msg_done_dbt_created)
        val debt = runBlocking { db.debts().observeAll().first().single() }
        assertEquals(listOf<Any?>(true, 10_000_00L, null), listOf(debt.existed, debt.outstandingMinor, debt.originTransactionId))
        assertEquals(5_000_00L, balance(wallet))
        opened = debt.id
        node("debt-existed-card")
        tap("debt-delete")
        confirm(R.string.dbt_deleted)
        assertNull(runBlocking { db.debts().debt(debt.id) })
        assertEquals(5_000_00L, balance(wallet))
    }
}
