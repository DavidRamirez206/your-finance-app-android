package com.yourfinanceapp.app.currencies

import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.currencies.data.CurrencyApi
import com.yourfinanceapp.app.currencies.data.CurrencySnapshot
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.support.FakeCommandApi
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.planned.domain.ConfirmationProposals
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Currencies and rates kept on the device for offline conversions (CUR). Today is 2026-03-10 in Bogotá. */
class CurrenciesTest : DatabaseTest() {
    private val rates by lazy { DeviceRates(db) }

    private fun d(text: String) = LocalDate.parse(text)

    private fun currency(code: String, owned: Boolean = true, local: Boolean = false) = CurrencyEntity(code, code, code, code, true, owned, local)

    private fun store(date: String, vararg units: Pair<String, String>) = runBlocking {
        db.currencies().upsertRates(units.map { ExchangeRateEntity(date, it.first, it.second, "frankfurter") })
    }

    private fun colombian() = runBlocking {
        db.currencies().upsertCurrencies(listOf(currency("COP", local = true), currency("USD"), currency("EUR", owned = false)))
    }

    @Test
    fun `FR-CUR-004 refresh keeps the user's currencies and asks only from the latest stored day`() = runBlocking {
        val asked = mutableListOf<String?>()
        val api = CurrencyApi { since ->
            asked += since
            CurrencySnapshot(
                "COP", listOf("COP", "USD"), listOf(currency("COP", local = true), currency("USD"), currency("EUR", owned = false)),
                listOf(ExchangeRateEntity("2026-03-09", "COP", "4000.000000000000", "frankfurter:BANREP")),
            )
        }
        val refresher = CurrencyRefresher(db, api)
        assertEquals(true, refresher.refresh())
        assertEquals(true, refresher.refresh())
        assertEquals(listOf(null, "2026-03-09"), asked)
        assertEquals(listOf("COP", "USD"), db.currencies().owned().map { it.code })
        assertEquals("COP", db.currencies().local()!!.code)
        // Without a connection the stored rates stay.
        assertEquals(false, CurrencyRefresher(db, CurrencyApi { null }).refresh())
        assertEquals("4000.000000000000", db.currencies().rateOn("COP", "2026-03-10")!!.unitsPerUsd)
    }

    @Test
    fun `AC-CUR-004-01 offline uses stored rate`() = runBlocking {
        colombian()
        store("2026-03-09", "COP" to "4000")
        assertEquals(4_000_000L, rates.toLocal(1_000, "USD", d("2026-03-10"), storedLocalRate = null))
        // AC-CUR-004-02: once uploaded, the server's rate of that date replaces it.
        assertEquals(4_050_000L, rates.toLocal(1_000, "USD", d("2026-03-10"), storedLocalRate = "4050.000000000000"))
    }

    @Test
    fun `AC-CUR-005-01 proposed amount`() = runBlocking {
        store("2026-03-10", "COP" to "3987.456")
        assertEquals(3_987_456L, rates.propose(1_000, "USD", "COP", d("2026-03-10")))
        // The same currency needs no rate; an unknown one proposes nothing.
        assertEquals(1_000L, rates.propose(1_000, "COP", "COP", d("2026-03-10")))
        assertNull(rates.propose(1_000, "USD", "JPY", d("2026-03-10")))
    }

    @Test
    fun `FR-CUR-004 a day without rates uses the latest earlier one`() = runBlocking {
        store("2026-03-06", "COP" to "4000", "EUR" to "0.9")
        store("2026-03-09", "COP" to "4100", "EUR" to "0.92")
        // Saturday 2026-03-07 takes Friday's rates.
        val saturday = rates.rate("USD", "COP", d("2026-03-07"))!!
        assertEquals(0, java.math.BigDecimal("4000").compareTo(saturday.rate))
        assertEquals(d("2026-03-06"), saturday.rateDate)
        // FR-CUR-005 edge case: two foreign currencies through the cross rate (100.00 EUR → COP on 2026-03-09).
        assertEquals(44_565_217L, rates.propose(10_000, "EUR", "COP", d("2026-03-09")))
        assertNull(rates.rate("USD", "COP", d("2026-03-01")))
    }

    @Test
    fun `BR-PLN-010 offline proposal for a planned payment in another currency`() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity("cat-rent", null, "expense", null, "housing_rent", "must", "cat_home_rent"))
        colombian()
        store("2026-03-09", "COP" to "4000")
        val planned = PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions)
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val id = ok(
            planned.create(
                PlannedPaymentInput(
                    id = java.util.UUID.randomUUID().toString(), type = TransactionType.EXPENSE, name = "Hosting", categoryId = "cat-rent", accountId = checking,
                    amountMinor = 10_000, currency = "USD", paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = d("2026-03-20"),
                ),
            ),
        )
        val occurrence = db.plans().occurrencesOf(id).single()
        val proposal = ConfirmationProposals(db, clock, rates).propose(occurrence.id)!!
        assertEquals(false, proposal.sameCurrency)
        assertEquals(40_000_000L, proposal.amountMinor)
        assertEquals(d("2026-03-09"), proposal.rateDate)
        later()
        ok(planned.confirm(occurrence.id, proposal.amountMinor))
        assertEquals(60_000_000L, db.ledger().account(checking)!!.balanceMinor)
    }

    private val server = FakeCommandApi()
    private val currencies by lazy { CurrencyUseCases(db, server, CurrencyRefresher(db, CurrencyApi { null }), clock) }

    @Test
    fun `AC-CUR-002-04 unused currency removed`() = runBlocking {
        colombian()
        assertEquals(CurrencyChange.Done, currencies.add("eur"))
        assertEquals(listOf("AddCurrency" to "{\"code\":\"EUR\"}"), server.sent.map { it.type to it.payload })
        assertEquals(listOf("COP", "EUR", "USD"), db.currencies().owned().map { it.code })
        assertEquals(CurrencyChange.Done, currencies.remove("EUR"))
        assertEquals(listOf("COP", "USD"), db.currencies().owned().map { it.code })
        // FR-CUR-003 A1: the provider has no rate, so the server refuses it.
        server.willAnswer(CommandResult.Rejected("FR-CUR-003", "error.fr_cur_003.provider_unavailable"))
        assertEquals(CurrencyChange.Refused("FR-CUR-003", "provider_unavailable"), currencies.add("CHF"))
    }

    @Test
    fun `AC-CUR-002-03 currency in use cannot be removed`() = runBlocking {
        colombian()
        account("Dollars", AccountType.SAVINGS, currency = "USD")
        // Refused on the device, also while the account waits to be uploaded, naming the account.
        assertEquals(CurrencyChange.Refused("BR-CUR-004", "account", "Dollars"), currencies.remove("USD"))
        assertEquals(CurrencyChange.Refused("BR-CUR-004", "local_currency"), currencies.remove("COP"))
        // What only the server knows (a budget) comes back with the name it gives.
        val sent = server.sent.size
        server.willAnswer(CommandResult.Rejected("BR-CUR-004", "error.br_cur_004.budget", mapOf("name" to "Trip")))
        assertEquals(CurrencyChange.Refused("BR-CUR-004", "budget", "Trip"), currencies.remove("EUR"))
        assertEquals(sent + 1, server.sent.size)
    }

    @Test
    fun `BR-XCT-009 changing the currencies needs a connection`() = runBlocking {
        colombian()
        server.willAnswer(CommandResult.TechnicalFailure("network"))
        assertEquals(CurrencyChange.NoConnection, currencies.add("EUR"))
        assertEquals(listOf("COP", "USD"), db.currencies().owned().map { it.code })
    }
}
