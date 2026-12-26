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
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OriginalAmount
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
    fun `AC-CUR-005-01 computed amount`() = runBlocking {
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
        // BR-CUR-005: a day before every stored rate uses the earliest one; a currency without any has no rate.
        assertEquals(d("2026-03-06"), rates.rate("USD", "COP", d("2026-03-01"))!!.rateDate)
        assertNull(rates.rate("USD", "JPY", d("2026-03-09")))
    }

    @Test
    fun `BR-CUR-006 a balance as it stood on a day without a rate has none, unlike a transaction of that day`() = runBlocking {
        store("2026-03-06", "COP" to "4000")
        assertNull(rates.rateOfDay("USD", "COP", d("2026-03-01")))
        assertEquals(d("2026-03-06"), rates.rateOfDay("USD", "COP", d("2026-03-08"))!!.rateDate)
        assertEquals(d("2026-03-06"), rates.rate("USD", "COP", d("2026-03-01"))!!.rateDate)
    }

    @Test
    fun `BR-PLN-010 a planned payment in another currency is confirmed offline at the stored rate and keeps what was planned`() = runBlocking {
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
        val exchange = Exchange("USD", "COP", rates.rate("USD", "COP", d("2026-03-10")))
        assertEquals(d("2026-03-09"), exchange.rate?.rateDate)
        later()
        // Planned in another currency, the amount in the account's is required.
        assertEquals("BR-PLN-010", rule(planned.confirm(occurrence.id)))
        ok(planned.confirm(occurrence.id, ok(exchange.record(10_000))))
        assertEquals(60_000_000L, db.ledger().account(checking)!!.balanceMinor)
        val recorded = db.ledger().transaction(db.plans().occurrence(occurrence.id)!!.transactionId!!)!!
        assertEquals(10_000L to "USD", recorded.originalAmountMinor to recorded.originalCurrency)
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

    private fun spend(account: String, minor: Long, original: OriginalAmount? = null) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = minor, accountId = account, categoryId = restaurant, paymentMethod = PaymentMethod.CASH, original = original)))
    }

    private fun worth(id: String) = runBlocking { db.ledger().transaction(id)!!.let { rates.toLocal(it.amountMinor, it.currency, d("2026-03-10"), it.localRate) } }

    @Test
    fun `AC-CUR-007-02 after the change each transaction is worth what the rate of its date says, and what was typed in the new currency exactly that`() = runBlocking {
        colombian()
        store("2026-03-09", "COP" to "4000")
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        val lunch = spend(checking, 4_000_000)
        // 10.00 USD that the bank charged as 41,234.56 COP.
        val book = spend(checking, 4_123_456, OriginalAmount.of(1_000, "USD"))
        // 13,000.00 COP paid from the dollars, as 3.25 USD.
        val snack = spend(dollars, 325, OriginalAmount.of(1_300_000, "COP"))
        assertEquals(listOf<Long?>(4_000_000, 4_123_456, 1_300_000), listOf(lunch, book, snack).map(::worth))
        assertEquals(CurrencyChange.Done, currencies.makeLocal("usd"))
        assertEquals("UpdatePreferences" to "{\"localCurrency\":\"USD\"}", server.sent.single().let { it.type to it.payload })
        assertEquals(listOf<Long?>(1_000, 1_000, 325), listOf(lunch, book, snack).map(::worth))
        // AC-CUR-007-01: no amount changed.
        assertEquals(listOf(4_000_000L, 4_123_456L, 325L), listOf(lunch, book, snack).map { db.ledger().transaction(it)!!.amountMinor })
        assertEquals(91_876_544L to 99_675L, balance(checking) to balance(dollars))
        // Already the local one: nothing to ask the server.
        assertEquals(CurrencyChange.Done, currencies.makeLocal("USD"))
        assertEquals(1, server.sent.size)
    }

    @Test
    fun `AC-CUR-007-04 the local currency does not change without its rates, without a connection or when the server refuses it`() = runBlocking {
        colombian()
        store("2026-03-09", "COP" to "4000")
        // The euro has no rate here and the server cannot be asked for it.
        assertEquals(CurrencyChange.NoConnection, currencies.makeLocal("EUR"))
        // It answers, but has none either.
        val without = CurrencyUseCases(db, server, CurrencyRefresher(db, CurrencyApi { CurrencySnapshot("COP", listOf("COP", "USD"), listOf(currency("COP", local = true), currency("USD"), currency("EUR")), emptyList()) }), clock)
        assertEquals(CurrencyChange.Refused("FR-CUR-007", "no_rates"), without.makeLocal("EUR"))
        assertEquals(0, server.sent.size)
        server.willAnswer(CommandResult.Rejected("FR-CUR-002", "error.fr_cur_002.not_a_user_currency"), CommandResult.TechnicalFailure("network"))
        assertEquals(CurrencyChange.Refused("FR-CUR-002", "not_a_user_currency"), currencies.makeLocal("USD"))
        assertEquals(CurrencyChange.NoConnection, currencies.makeLocal("USD"))
        assertEquals("COP", db.currencies().local()!!.code)
    }

    @Test
    fun `BR-XCT-009 changing the currencies needs a connection`() = runBlocking {
        colombian()
        server.willAnswer(CommandResult.TechnicalFailure("network"))
        assertEquals(CurrencyChange.NoConnection, currencies.add("EUR"))
        assertEquals(listOf("COP", "USD"), db.currencies().owned().map { it.code })
    }
}
