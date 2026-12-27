package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.time.PeriodOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Accounts: what is offered and searched, the balance chart and the overall balance (FR-ACC-002 to FR-ACC-013). */
class AccountCriteriaTest : SharedThingsTest() {
    private val history by lazy { TransactionHistory(db) }
    private val statistics by lazy { StatisticsUseCases(StatisticsSource(db, DeviceRates(db), clock)) }

    private fun excluded(name: String, balance: Long): String = runBlocking {
        ok(accounts.create(AccountInput(name = name, description = name, type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32", initialBalanceMinor = balance, excludedFromStatistics = true)))
    }

    private fun dollars(rates: List<Pair<String, String>>): String {
        runBlocking {
            db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "US$", "US dollar", "Dólar", hasRates = true, owned = true, isLocal = false)))
            db.currencies().upsertRates(rates.map { (day, cop) -> ExchangeRateEntity(day, "COP", cop, "test") })
        }
        return account("Dollars", AccountType.SAVINGS, 10_000, "USD")
    }

    @Test
    fun `AC-ACC-002-02 an income is offered the cash account and not the credit card`() = runBlocking {
        me()
        val wallet = account("Wallet")
        val card = visa()
        val offered = history.observeAccounts("", TransactionType.INCOME).first().map { it.id }
        assertTrue(wallet in offered)
        assertTrue(card !in offered)
    }

    @Test
    fun `AC-ACC-007-02 searching "ahorros" finds "Ahórros"`() = runBlocking {
        me()
        account("Ahórros", AccountType.SAVINGS)
        account("Wallet")
        assertEquals(listOf("Ahórros"), history.observeAccounts("ahorros").first().map { it.name })
    }

    @Test
    fun `AC-ACC-008-01 the chart of an account created on 1 January has 31 points in March`() = runBlocking {
        me()
        deviceNow = Instant.parse("2026-01-01T15:00:00Z")
        val wallet = account("Wallet", balance = 10_000_000)
        // AC-ACC-008-02: 100,000.00 at the start of 10 March, −30,000.00 at 09:00 and +10,000.00 at 18:00 Bogotá time.
        deviceNow = Instant.parse("2026-03-10T14:00:00Z")
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 3_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        deviceNow = Instant.parse("2026-03-10T23:00:00Z")
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 1_000_000, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH)))
        deviceNow = Instant.parse("2026-03-31T15:00:00Z")
        val chart = accounts.chart(wallet)!!
        assertEquals(31, chart.points.size)
        assertEquals(LocalDate.parse("2026-03-01"), chart.points.first().date)
        assertEquals(listOf("2026-03-01", "2026-03-11", "2026-03-21", "2026-03-31").map(LocalDate::parse), chart.labels)
        val byDay = chart.points.associate { it.date.toString() to it.balanceMinor }
        assertEquals(10_000_000, byDay["2026-03-09"])
        assertEquals(8_000_000, byDay["2026-03-10"])
        assertEquals(8_000_000, byDay["2026-03-31"])
        // An account younger than 30 days has no balance before it existed; an unknown one has no chart.
        val young = account("Young", balance = 5_000)
        assertNull(accounts.chart(young)!!.points.first { it.date.toString() == "2026-03-30" }.balanceMinor)
        assertEquals(5_000, accounts.chart(young)!!.points.last().balanceMinor)
        assertNull(accounts.chart("a-none"))
    }

    @Test
    fun `AC-ACC-006-01 an excluded account leaves the overall balance`() = runBlocking {
        me()
        account("Wallet", balance = 10_000_000)
        excluded("Old savings", 90_000_000)
        assertEquals(10_000_000, statistics.overallBalance())
    }

    @Test
    fun `AC-ACC-006-02 a transfer to an excluded account is no expense and lowers the balance`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 10_000_000)
        val old = excluded("Old savings", 90_000_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 5_000_000, sourceAccountId = wallet, destinationAccountId = old, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        assertEquals(0, statistics.cashFlow(PeriodOption.THIS_MONTH).expensesMinor)
        assertEquals(5_000_000, statistics.overallBalance())
    }

    @Test
    fun `AC-ACC-013-01 the overall balance converts, counts the debt and leaves the excluded account out`() = runBlocking {
        me()
        account("Wallet", balance = 100_000_000)
        dollars(listOf("2026-03-09" to "4000"))
        visa(balance = -30_000_000)
        excluded("Old", 50_000_000)
        assertEquals(110_000_000, statistics.overallBalance())
    }

    @Test
    fun `AC-ACC-013-02 dollars bought at 4,000 count at today's 4,500`() = runBlocking {
        me()
        dollars(listOf("2026-03-01" to "4000", "2026-03-10" to "4500"))
        assertEquals(45_000_000, statistics.overallBalance())
    }

    @Test
    fun `BR-ACC-017 a deleted transaction leaves the chart, and an account from the server keeps its creation day`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 10_000_000)
        later()
        val spent = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        later()
        ok(transactions.delete(spent))
        assertEquals(10_000_000, accounts.chart(wallet)!!.points.last().balanceMinor)
        // From the server: created on 5 March; without the date, every day has the current balance.
        feed.row("account", """{"id":"a-old","user_id":"me","name":"Old","type":"cash","currency":"COP","color":"#000000","initial_balance_minor":0,"balance_minor":700,"created_at":"2026-03-05T12:00:00Z"}""")
        feed.row("account", """{"id":"a-plain","user_id":"me","name":"Plain","type":"cash","currency":"COP","color":"#000000","initial_balance_minor":0,"balance_minor":700}""")
        download()
        assertNull(accounts.chart("a-old")!!.points.first { it.date.toString() == "2026-03-04" }.balanceMinor)
        assertEquals(700, accounts.chart("a-old")!!.points.first { it.date.toString() == "2026-03-05" }.balanceMinor)
        assertTrue(accounts.chart("a-plain")!!.points.all { it.balanceMinor == 700L })
    }

    @Test
    fun `BR-TRX-030 the chart of an account places a movement on the day it happened`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000)
        later(6 * 86_400)
        val today = java.time.LocalDate.ofInstant(deviceNow, java.time.ZoneId.of("America/Bogota"))
        ok(transactions.record(com.yourfinanceapp.app.transactions.domain.TransactionInput(type = com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, amountMinor = 4_000, accountId = wallet,
            categoryId = groceries, paymentMethod = com.yourfinanceapp.rules.ledger.PaymentMethod.CASH, occurredOn = today.minusDays(2))))
        val entry = db.ledger().datedEntries(wallet).single()
        assertEquals(today.minusDays(2), java.time.Instant.ofEpochMilli(entry.happenedAt).atZone(java.time.ZoneId.of("America/Bogota")).toLocalDate())
        assertEquals(6_000L, balance(wallet))
    }
}
