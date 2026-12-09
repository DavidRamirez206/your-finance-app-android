package com.yourfinanceapp.app.warranties

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.warranties.domain.WarrantyUseCases
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The warranties list on the device (FR-WAR-002, FR-WAR-005). */
class WarrantiesTest : SharedThingsTest() {
    private val warranties by lazy { WarrantyUseCases(db, clock) }

    private fun bought(wallet: String, at: String, months: Int, note: String?, product: String? = null, payee: String? = null): String = runBlocking {
        deviceNow = Instant.parse(at)
        ok(
            transactions.record(
                TransactionInput(
                    type = TransactionType.EXPENSE, amountMinor = 30_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH,
                    note = note, counterpartyId = payee, warrantyMonths = months, warrantyProduct = product,
                ),
            ),
        )
    }

    @Test
    fun `AC-WAR-005-01 the product is the note and the store is the payee`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        db.counterparties().upsert(CounterpartyEntity("cp-store", "Home", "Store"))
        bought(wallet, "2026-03-10T15:00:00Z", 12, "Blender", payee = "cp-store")
        val row = warranties.list().single()
        assertEquals("Blender", row.product)
        assertEquals("Home Store", row.store)
        assertEquals(LocalDate.parse("2027-03-10"), row.expiryDate)
        // A named product wins over the note; without payee the store is empty.
        bought(wallet, "2026-03-10T15:01:00Z", 6, "Gift", product = "Kettle")
        assertEquals("Kettle", warranties.list().first().product)
        assertNull(warranties.list().first().store)
    }

    @Test
    fun `FR-WAR-002 active warranties first, soonest first, then the expired ones`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 900_000_000)
        bought(wallet, "2025-01-31T15:00:00Z", 1, "Old phone")
        bought(wallet, "2026-01-10T15:00:00Z", 12, "Fridge")
        bought(wallet, "2026-02-10T15:00:00Z", 2, "Headphones")
        val gone = bought(wallet, "2026-02-11T15:00:00Z", 2, "Returned")
        ok(transactions.delete(gone))
        deviceNow = Instant.parse("2026-03-10T15:00:00Z")
        val list = warranties.list()
        assertEquals(listOf("Headphones", "Fridge", "Old phone"), list.map { it.product })
        assertEquals(listOf(true, true, false), list.map { it.active })
        assertEquals(31L, list.first().daysLeft)
        // BR-WAR-002: 31 January plus one month is the month's last day.
        assertEquals(LocalDate.parse("2025-02-28"), list.last().expiryDate)
    }
}
