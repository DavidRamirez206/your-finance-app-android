package com.yourfinanceapp.app.statistics

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.CashActivity
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.CashLineAmount
import com.yourfinanceapp.rules.statistics.IncomeView
import com.yourfinanceapp.rules.statistics.KeyAmount
import com.yourfinanceapp.rules.time.PeriodOption
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Income by source and the detailed cash flow (FR-STA-024, FR-STA-025) from what the device holds. */
class CashStatementTest : SharedThingsTest() {
    private val statistics by lazy { StatisticsUseCases(StatisticsSource(db, DeviceRates(db), clock)) }
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }

    private fun at(day: String) { deviceNow = Instant.parse("${day}T15:00:00Z") }

    private fun record(type: TransactionType, amount: Long, account: String, category: String, method: PaymentMethod = PaymentMethod.BANK_TRANSFER, payer: String? = null, vararg tags: String) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = category, paymentMethod = method, counterpartyId = payer, tagIds = tags.toList())))
    }

    private fun move(from: String, to: String, amount: Long, arrives: Long? = null) = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount, sourceAccountId = from, destinationAccountId = to, destinationAmountMinor = arrives, paymentMethod = PaymentMethod.BANK_TRANSFER)))
    }

    private fun rates(vararg copPerUsd: Pair<String, String>) = runBlocking { db.currencies().upsertRates(copPerUsd.map { (day, units) -> ExchangeRateEntity(day, "COP", units, "test") }) }

    private lateinit var checking: String
    private lateinit var savings: String
    private lateinit var wallet: String
    private lateinit var visa: String
    private lateinit var old: String

    /** The accounts of the data set S1 as they were on February 20, and its March, with the restaurant paid with the Visa. */
    private fun s1() {
        me()
        rates("2026-02-01" to "3900", "2026-03-31" to "4000")
        at("2026-02-20")
        checking = account("Checking", AccountType.CHECKING, 82_400_000)
        savings = account("Savings", AccountType.SAVINGS, 500_000_000)
        wallet = account("Wallet", AccountType.CASH, 50_000_000)
        account("Dollars", AccountType.SAVINGS, 50_000, "USD")
        visa = visa(balance = -60_000_000)
        old = runBlocking { ok(accounts.create(AccountInput(name = "Old", description = "x", type = AccountType.CASH, currency = "COP", color = "#2E7D32", initialBalanceMinor = 125_000_000, excludedFromStatistics = true))) }
        runBlocking {
            db.ledger().upsertCategory(CategoryEntity("cat-home", null, "expense", "Housing", null, icon = "cat_other_other"))
            db.ledger().upsertCategory(CategoryEntity("cat-rent", "cat-home", "expense", "Rent", null, icon = "cat_other_other"))
            db.ledger().upsertCategory(CategoryEntity("cat-sale", null, "income", "Sale", null, icon = "cat_other_other"))
            db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Gómez"))
        }
        at("2026-03-05")
        record(TransactionType.INCOME, 500_000_000, checking, salary, payer = "cp-luis", tags = arrayOf(tag("fixed")))
        record(TransactionType.INCOME, 100_000_000, checking, "cat-sale")
        record(TransactionType.EXPENSE, 80_000_000, checking, groceries)
        record(TransactionType.EXPENSE, 40_000_000, visa, restaurant, PaymentMethod.CREDIT_CARD)
        record(TransactionType.EXPENSE, 150_000_000, checking, "cat-rent")
        move(checking, savings, 100_000_000)
        move(checking, visa, 40_000_000)
        later()
        runBlocking { ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = wallet, amountMinor = 30_000_000, dueDate = LocalDate.parse("2026-05-01")))) }
        record(TransactionType.EXPENSE, 25_000_000, old, groceries, PaymentMethod.CASH)
        at("2026-03-31")
    }

    private fun total(line: CashLine, amount: Long, category: String? = null) = CashLineAmount(line, category, amount)

    @Test
    fun `AC-STA-025-01 the everyday money of March, from its start to its end, line by line`() = runBlocking {
        s1()
        val (period, cash) = statistics.cashStatement(PeriodOption.THIS_MONTH)
        assertEquals("2026-03-01" to "2026-03-31", period.start.toString() to period.end.toString())
        // 6,324,000.00 in pesos and 500.00 USD at 3,900.00.
        assertEquals(632_400_000L + 195_000_000, cash.openingMinor)
        assertEquals(
            listOf(
                total(CashLine.INCOME, 500_000_000, salary), total(CashLine.INCOME, 100_000_000, "cat-sale"),
                total(CashLine.EXPENSE, -150_000_000, "cat-home"), total(CashLine.EXPENSE, -80_000_000, groceries),
                total(CashLine.LENT, -30_000_000), total(CashLine.CREDIT_PAID, -40_000_000),
            ),
            cash.lines,
        )
        // The dollars, at 4,000.00, are worth 50,000.00 more; the restaurant counts when the card is paid.
        assertEquals(5_000_000L to 40_000_000L, cash.exchangeMinor to cash.onCreditMinor)
        assertEquals(0L to 0L, cash.addedMinor to cash.othersMinor)
        assertEquals(statistics.available(), cash.closingMinor)
        assertEquals(statistics.cashFlow(PeriodOption.THIS_MONTH).netMinor, cash.net(CashActivity.OPERATING) - cash.onCreditMinor)
    }

    @Test
    fun `AC-STA-025-06 a period already over ends on its last day, and what came later is not in it`() = runBlocking {
        s1()
        val march = statistics.cashStatement(PeriodOption.THIS_MONTH).second
        at("2026-04-02")
        record(TransactionType.EXPENSE, 7_000_000, checking, groceries)
        val (period, cash) = statistics.cashStatement(PeriodOption.LAST_MONTH)
        assertEquals("2026-03-31", period.end.toString())
        assertEquals(march, cash)
        val april = statistics.cashStatement(PeriodOption.THIS_MONTH)
        // The month still running ends today.
        assertEquals("2026-04-02", april.first.end.toString())
        assertEquals(march.closingMinor to listOf(total(CashLine.EXPENSE, -7_000_000, groceries)), april.second.openingMinor to april.second.lines)
    }

    @Test
    fun `AC-STA-025-03 accounts added in the period, what others recorded and other accounts have their own line`() = runBlocking {
        me()
        at("2026-02-20")
        val house = account("House", AccountType.SAVINGS, 20_000_000)
        val fund = account("Fund", AccountType.INVESTMENT, 10_000_000)
        val hidden = ok(accounts.create(AccountInput(name = "Hidden", description = "x", type = AccountType.CASH, currency = "COP", color = "#2E7D32", initialBalanceMinor = 1_000_000, excludedFromStatistics = true)))
        at("2026-03-05")
        val pocket = account("Pocket", AccountType.CASH, 3_000_000)
        move(house, fund, 5_000_000)
        move(fund, house, 1_000_000)
        move(house, hidden, 2_000_000)
        db.outbox().deleteAll()
        feed.row(
            "transaction",
            """{"id":"t-luis","user_id":"u-luis","author_id":"u-luis","type":"expense","amount_minor":4000000,"currency":"COP","account_id":"$house","source_account_id":null,"destination_account_id":null,
               "category_id":"$groceries","note":null,"payment_method":"cash","group_id":null,"origin":"manual","recorded_at":"2026-03-06T11:00:00Z","recorded_zone":"America/Bogota","deleted":false,"access":"joint"}""",
        )
        feed.row(
            "account_entry",
            """{"account_id":"$house","sequence":9,"transaction_id":"t-luis","delta_minor":-4000000,"balance_after_minor":10000000,"recorded_at":"2026-03-06T11:00:00Z","deleted":false}""",
        )
        download()
        db.ledger().setBalance(house, balance(house) - 4_000_000, 9)
        at("2026-03-10")
        val cash = statistics.cashStatement(PeriodOption.THIS_MONTH).second
        assertEquals(listOf(total(CashLine.PUT_ASIDE, -7_000_000), total(CashLine.TAKEN_BACK, 1_000_000)), cash.lines)
        assertEquals(20_000_000L to 3_000_000L, cash.openingMinor to cash.addedMinor)
        assertEquals(-4_000_000L to 0L, cash.othersMinor to cash.exchangeMinor)
        assertEquals(balance(house) + balance(pocket), cash.closingMinor)
    }

    @Test
    fun `AC-STA-025-07 an account without a rate is left out whole, and money moved between currencies is not an activity`() = runBlocking {
        me()
        at("2026-02-20")
        val pesos = account("Pesos", AccountType.CHECKING, 100_000_000)
        val dollars = account("Dollars", AccountType.SAVINGS, 0, "USD")
        account("Euros", AccountType.SAVINGS, 99_900, "EUR")
        rates("2026-02-01" to "4000")
        at("2026-03-05")
        // 400,000.00 COP became 95.00 USD: at 4,000.00 each, 20,000.00 were lost in the exchange.
        move(pesos, dollars, 40_000_000, arrives = 9_500)
        val cash = statistics.cashStatement(PeriodOption.THIS_MONTH).second
        assertEquals(emptyList(), cash.lines)
        assertEquals(100_000_000L to 98_000_000L, cash.openingMinor to cash.closingMinor)
        assertEquals(-2_000_000L, cash.exchangeMinor)
        // Without a local currency yet there is nothing to compute in.
        db.currencies().upsertCurrencies(db.currencies().owned().map { it.copy(isLocal = false) })
        assertEquals(0L, statistics.cashStatement(PeriodOption.THIS_MONTH).second.closingMinor)
    }

    @Test
    fun `AC-STA-024-03 the income of the month by category, by payer and by tag`() = runBlocking {
        s1()
        assertEquals(listOf(KeyAmount(salary, 500_000_000), KeyAmount("cat-sale", 100_000_000)), statistics.incomeBySource(PeriodOption.THIS_MONTH, IncomeView.CATEGORY))
        assertEquals(listOf(KeyAmount("cp-luis", 500_000_000), KeyAmount(null, 100_000_000)), statistics.incomeBySource(PeriodOption.THIS_MONTH, IncomeView.PAYER))
        assertEquals(listOf(KeyAmount("tag-fixed", 500_000_000), KeyAmount(null, 100_000_000)), statistics.incomeBySource(PeriodOption.THIS_MONTH, IncomeView.TAG))
    }

    @Test
    fun `AC-STA-024-05 the month that ended is seen whole in the next one`() = runBlocking {
        s1()
        at("2026-04-01")
        assertEquals(emptyList(), statistics.incomeBySource(PeriodOption.THIS_MONTH, IncomeView.CATEGORY))
        assertEquals(600_000_000L, statistics.incomeBySource(PeriodOption.LAST_MONTH, IncomeView.CATEGORY).sumOf { it.amountMinor })
    }
}
