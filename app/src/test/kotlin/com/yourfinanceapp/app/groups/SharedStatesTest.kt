package com.yourfinanceapp.app.groups

import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.debts.linkedDebtsOf
import com.yourfinanceapp.app.ui.groups.groupOf
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the screens of shared things read from the device. */
class SharedStatesTest : SharedThingsTest() {
    private val groups by lazy { GroupUseCases(db, online, DeviceRates(db), clock) }
    private val names = DefaultCategoryNames { it }

    @Test
    fun `FR-GRP-004 a group offers the user's own accounts, never a joint one`() = runBlocking {
        me()
        feed.row("grp", """{"id":"g-home","owner_id":"me","name":"Home","color":"#2E7D32"}""")
        download()
        member("group", "g-home", "me", "owner")
        member("group", "g-home", "u-luis")
        val wallet = account("Wallet", balance = 10_000_000)
        val house = account("House")
        member("account", house, "me", "owner")
        member("account", house, "u-luis")
        later()
        val spent = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        val state = assertNotNull(groupOf(db, groups, names, "g-home"))
        assertTrue(state.owner)
        assertEquals(listOf(wallet), state.shareable.map { it.id })
        assertEquals(listOf(spent), state.attachable.map { it.id })
        assertEquals("u-luis G", state.names["u-luis"])
        assertNull(groupOf(db, groups, names, "g-gone"))
    }

    @Test
    fun `BR-DBT-012 the other person is a friend, or the contact of the debt once they are not`() = runBlocking {
        me()
        fun link(id: String, lender: String, borrower: String) = feed.row("debt_link",
            """{"id":"$id","lender_id":"$lender","borrower_id":"$borrower","lender_debt_id":"d-$id","borrower_debt_id":null,"currency":"COP","amount_minor":100,"due_date":"2026-04-30","state":"pending"}""")
        link("l-1", "u-luis", "me")
        link("l-2", "u-gone", "me")
        download()
        db.social().upsertFriend(FriendEntity("f-1", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, 0))
        db.counterparties().upsertRow(CounterpartyEntity("cp-luis", "Luis", "G", linkedUsername = "luis.x"))
        val debts = linkedDebtsOf(db).debts
        assertEquals(listOf("Luis G", null), debts.map { it.other })
        assertTrue(debts.all { it.offered && it.debt == null })
    }
}
