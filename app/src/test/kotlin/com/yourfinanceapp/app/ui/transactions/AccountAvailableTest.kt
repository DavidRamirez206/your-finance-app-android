package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.rules.ledger.AccountType
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** BR-ACC-004: what each type of account lets out, said while the amount is typed. */
class AccountAvailableTest {
    private fun available(type: AccountType, balance: Long, limit: Long? = null) = AccountOption("a", "A", type, "COP", "#000000", balance, creditLimitMinor = limit).availableMinor

    @Test
    fun `BR-ACC-004 an account gives what it holds, a card its limit, and a loan has no floor`() {
        assertEquals(500, available(AccountType.CASH, 500))
        assertEquals(700, available(AccountType.CREDIT_CARD, -300, 1_000))
        assertNull(available(AccountType.CREDIT_CARD, -300))
        assertNull(available(AccountType.LOAN, -300))
    }
}
