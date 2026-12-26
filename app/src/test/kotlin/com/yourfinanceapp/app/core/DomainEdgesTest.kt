package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.counterparties.domain.LinkResult
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Refusals of categories, payees and confirmation proposals when what they need is gone or not allowed (BR-XCT-008). */
class DomainEdgesTest : DatabaseTest() {
    private val categories by lazy { CategoryUseCases(db, Outbox(db.outbox()), clock) { null } }
    private var linkAnswer: LinkAnswer = LinkAnswer.NoConnection
    private val counterparties by lazy {
        CounterpartyUseCases(db, Outbox(db.outbox()), clock, object : CounterpartyApi {
            override suspend fun link(counterpartyId: String, username: String): LinkAnswer = linkAnswer
        })
    }

    @Test
    fun `BR-CAT-008 a category needs a type or a parent the device has, of the same type`() = runBlocking {
        assertEquals("BR-XCT-008", rule(categories.create("Snacks", "cat_food_snacks", parentId = "c-gone")))
        assertEquals("BR-CAT-008", rule(categories.create("Snacks", "cat_food_snacks")))
        assertEquals("BR-CAT-008", rule(categories.create("Snacks", "cat_food_snacks", type = "transfer")))
        assertTrue(rule(categories.create("Snacks", "cat_food_snacks", type = "income", parentId = restaurant)).isNotEmpty())
        val sub = ok(categories.create("Snacks", "cat_food_snacks", type = "expense", parentId = restaurant))
        assertEquals("BR-XCT-008", rule(categories.update("c-gone", "x", "none", "cat_food_snacks")))
        assertEquals("BR-XCT-008", rule(categories.setVisibility("c-gone", false)))
        assertEquals("BR-XCT-008", rule(categories.delete("c-gone")))
        // BR-CAT-006: hiding the parent hides its subcategories; a subcategory of a hidden parent cannot be shown.
        ok(categories.setVisibility(restaurant, false))
        assertEquals(false, db.ledger().category(sub)!!.visible)
        assertTrue(rule(categories.setVisibility(sub, true)).isNotEmpty())
        ok(categories.setVisibility(restaurant, true))
        ok(categories.setVisibility(sub, true))
        // BR-CAT-004: one in use is not deleted.
        val wallet = account("Wallet", balance = 100_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100, accountId = wallet, categoryId = sub, paymentMethod = PaymentMethod.CASH)))
        assertTrue(rule(categories.delete(sub)).isNotEmpty())
        categories.observeChoices("expense").first()
        Unit
    }

    @Test
    fun `BR-CPT-004 a payee the device does not have, or one in use, and every answer of a link`() = runBlocking {
        assertEquals("BR-XCT-008", rule(counterparties.rename("cp-gone", "Luis", "Gómez")))
        assertEquals("BR-XCT-008", rule(counterparties.unlink("cp-gone")))
        assertEquals("BR-XCT-008", rule(counterparties.delete("cp-gone")))
        db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Gómez"))
        db.social().upsertFriend(com.yourfinanceapp.app.core.db.FriendEntity("f-1", "u-1", "luis.x", "Luis", "Gómez", "avatar_fox", null, 0))
        linkAnswer = LinkAnswer.Refused("BR-CPT-003", "error.br_cpt_003.not_friend")
        assertEquals(LinkResult.Refused("BR-CPT-003", "not_friend"), counterparties.link("cp-luis", "u-1"))
        linkAnswer = LinkAnswer.Refused("BR-CPT-003", "short")
        assertEquals(LinkResult.Refused("BR-CPT-003", null), counterparties.link("cp-luis", "u-1"))
        linkAnswer = LinkAnswer.Linked("luis.x")
        assertEquals(LinkResult.Linked("luis.x"), counterparties.link("cp-luis", "u-1"))
    }
}
