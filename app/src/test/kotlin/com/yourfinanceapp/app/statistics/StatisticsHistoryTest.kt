package com.yourfinanceapp.app.statistics

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.Reading.Key.reading
import com.yourfinanceapp.app.core.db.CreditLimitChangeEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtLinkEntity
import com.yourfinanceapp.app.core.db.DebtLinkEventEntity
import com.yourfinanceapp.app.core.db.DebtRecordEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.CreditLimits
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** DEC-164 and DEC-165: the limits each card had, and the debts as they stood, on each past day. */
class StatisticsHistoryTest : SharedThingsTest() {
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val statistics by lazy { StatisticsUseCases(source) }
    private fun d(text: String) = LocalDate.parse(text)
    private fun ms(text: String) = Instant.parse(text).toEpochMilli()

    private fun visaInput(id: String, limit: Long) = AccountInput(
        id = id, name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32",
        initialBalanceMinor = 0, creditLimitMinor = limit, interestRate = BigDecimal("24.00"), rateType = RateType.NAMV,
    )

    @Test
    fun `AC-STA-016-02 every limit is kept from the time it was set, under the id the server gives it`() = runBlocking {
        me()
        val card = visa(limit = 200_000_000)
        val created = deviceNow
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 50_000_000, accountId = card, categoryId = groceries, paymentMethod = PaymentMethod.CREDIT_CARD)))
        later()
        val lowered = deviceNow
        ok(accounts.update(visaInput(card, 100_000_000)))
        later()
        // Saving the card again without touching the limit records nothing.
        ok(accounts.update(visaInput(card, 100_000_000).copy(name = "Visa Gold")))
        val rows = db.creditLimits().of(card)
        assertEquals(listOf(200_000_000L, 100_000_000L), rows.map { it.limitMinor })
        assertEquals(listOf(created, lowered).map { CreditLimits.changeId(card, it) }, rows.map { it.id })
        // The day ended with 500,000.00 owed of 1,000,000.00.
        assertEquals(0, BigDecimal("50").compareTo(statistics.utilizationByCard(PeriodOption.THIS_MONTH).single().period.maximum))
    }

    @Test
    fun `AC-STA-016-02 a day uses the limit in force at its end, and the downloaded record replaces the local one`() = runBlocking {
        me()
        val card = visa(limit = 200_000_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 50_000_000, accountId = card, categoryId = groceries, paymentMethod = PaymentMethod.CREDIT_CARD)))
        // The same record arriving from the server keeps one row.
        val local = db.creditLimits().of(card).single()
        db.creditLimits().upsert(local.copy(version = 7))
        assertEquals(1, db.creditLimits().of(card).size)
        // A record from before the card existed is never used for a day the card did not exist.
        db.creditLimits().upsert(CreditLimitChangeEntity("old", card, 100_000_000, ms("2026-02-01T15:00:00Z")))
        val days = source.cardDays(listOf(d("2026-03-09"), d("2026-03-10"))).entries.single { it.key.id == card }.value
        assertEquals(listOf(200_000_000L), days.map { it.limitMinor })
    }

    @Test
    fun `NFR-PERF-005 the balances of many days come from what was read once`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 10_000_000)
        suspend fun spent(amountMinor: Long, at: String) {
            deviceNow = Instant.parse(at)
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        }
        spent(1_000_000, "2026-03-12T15:00:00Z")
        spent(2_000_000, "2026-03-14T15:00:00Z")
        suspend fun on(day: String) = source.accountsAt(d(day)).single().balanceMinor
        reading {
            assertEquals(listOf(10_000_000L, 9_000_000L), listOf(on("2026-03-11"), on("2026-03-13")))
            // What is recorded while the figures are computed is of the next time: all of them tell the same moment.
            spent(4_000_000, "2026-03-15T15:00:00Z")
            assertEquals(7_000_000L, on("2026-03-14"))
        }
        assertEquals(listOf(10_000_000L, 9_000_000L, 7_000_000L, 3_000_000L), listOf("2026-03-11", "2026-03-13", "2026-03-14", "2026-03-15").map { on(it) })
    }

    @Test
    fun `AC-STA-009-03 a purchase in installments counts once, in its installments`() = runBlocking {
        me()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val card = goesDown(visa(limit = 500_000_000))
        suspend fun bought(amountMinor: Long, account: String, installments: Int = 1) {
            later()
            val method = if (account == card) PaymentMethod.CREDIT_CARD else PaymentMethod.BANK_TRANSFER
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = account, categoryId = groceries, paymentMethod = method, installments = installments)))
        }
        bought(1_000_000, checking)
        deviceNow = Instant.parse("2026-04-05T15:00:00Z")
        bought(120_000_000, card, installments = 12)
        bought(5_000_000, card)
        bought(30_000_000, checking)
        deviceNow = Instant.parse("2026-05-02T15:00:00Z")
        val forecast = statistics.forecast(PeriodOption.NEXT_30_DAYS)
        // The installment of May 5: 100,000.00 of principal and 2 % of 1,200,000.00.
        assertEquals(listOf(12_400_000L, 35_000_000L), listOf(forecast.plannedExpensesMinor, forecast.expectedExpensesMinor))
        assertEquals(469_000_000L - 12_400_000L - 35_000_000L, forecast.finalBalanceMinor)
    }

    @Test
    fun `AC-STA-026-02 a coffee with the credit card counts the day it is bought, and paying the card never does`() = runBlocking {
        me()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        val card = visa()
        suspend fun spent(amountMinor: Long, account: String, category: String, installments: Int = 1) {
            later()
            val method = if (account == card) PaymentMethod.CREDIT_CARD else PaymentMethod.BANK_TRANSFER
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amountMinor, accountId = account, categoryId = category, paymentMethod = method, installments = installments)))
        }
        // Nothing recorded yet: there is no limit to suggest.
        assertNull(statistics.smallExpenses(PeriodOption.THIS_MONTH).spending)
        spent(400_000, card, restaurant)
        spent(350_000, checking, groceries)
        spent(9_000_000, checking, groceries)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 400_000, sourceAccountId = checking, destinationAccountId = card, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        val view = statistics.smallExpenses(PeriodOption.THIS_MONTH)
        assertEquals(500_000L to false, view.suggestedMinor to view.chosen)
        val small = view.spending!!
        assertEquals(listOf(500_000L, 750_000L, 2L, 400_000L, 9_750_000L), listOf(small.limitMinor, small.totalMinor, small.count.toLong(), small.wantMinor, small.spentMinor))
        assertEquals(listOf(restaurant to 400_000L, groceries to 350_000L), small.groups.map { it.categoryId to it.totalMinor })
    }

    @Test
    fun `AC-STA-026-04 the chosen limit counts while the local currency is the one it was chosen in`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 50_000_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 700_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        suspend fun chosen(limit: Long, currency: String) = db.preferences().upsert(PreferencesEntity(smallExpenseMinor = limit, smallExpenseCurrency = currency))
        chosen(600_000, "COP")
        statistics.smallExpenses(PeriodOption.THIS_MONTH).let { assertEquals(listOf<Any?>(600_000L, 0, 1_000_000L, true), listOf(it.spending!!.limitMinor, it.spending.count, it.suggestedMinor, it.chosen)) }
        chosen(600, "USD")
        statistics.smallExpenses(PeriodOption.THIS_MONTH).let { assertEquals(listOf<Any?>(1_000_000L, 1, false), listOf(it.spending!!.limitMinor, it.spending.count, it.chosen)) }
    }

    @Test
    fun `AC-STA-016-03 without any record a day uses the current limit`() = runBlocking {
        me()
        val card = visa(limit = 200_000_000)
        db.creditLimits().deleteOf(card)
        val days = source.cardDays(listOf(d("2026-03-10"))).entries.single { it.key.id == card }.value
        assertEquals(listOf(200_000_000L), days.map { it.limitMinor })
    }

    /** Ana lent Luis 300,000.00 on March 1 (repaid 100,000.00 on March 10) and Eva 50,000.00 linked on March 12 (+20,000.00 on March 20). */
    private fun debts(wallet: String) = runBlocking {
        db.debts().upsert(DebtEntity("d-luis", "lent", "cp-luis", wallet, "COP", 30_000_000, 20_000_000, "2026-06-01", "active", null, ms("2026-03-01T15:00:00Z")))
        db.ledger().upsertTransactionRow(TransactionEntity(id = "t-repay", type = "income", amountMinor = 10_000_000, currency = "COP", accountId = wallet, paymentMethod = null, recordedAt = ms("2026-03-10T15:00:00Z"), recordedZone = "America/Bogota"))
        db.debts().upsertRecord(DebtRecordEntity("r-1", "d-luis", "repay", wallet, 10_000_000, null, "t-repay", ms("2026-03-10T16:00:00Z")))
        db.debts().upsert(DebtEntity("d-eva", "lent", "cp-eva", wallet, "COP", 5_000_000, 7_000_000, "2026-06-01", "active", null, ms("2026-03-12T15:00:00Z")))
        db.links().upsertLink(DebtLinkEntity("l-eva", "me", "u-eva", "d-eva", "d-eva-2", "COP", 5_000_000, "2026-06-01", "accepted", 1))
        db.links().upsertEvent(DebtLinkEventEntity("e-1", "l-eva", "adjustment", "me", 2_000_000, null, "accepted", ms("2026-03-15T15:00:00Z"), 1, decidedAt = ms("2026-03-20T15:00:00Z")))
        // Declined and pending changes never moved the amount.
        db.links().upsertEvent(DebtLinkEventEntity("e-2", "l-eva", "adjustment", "me", 9_000_000, null, "declined", ms("2026-03-16T15:00:00Z"), 1, decidedAt = ms("2026-03-17T15:00:00Z")))
        db.links().upsertEvent(DebtLinkEventEntity("e-3", "l-eva", "adjustment", "me", 9_000_000, null, "pending", ms("2026-03-21T15:00:00Z"), 1))
    }

    @Test
    fun `AC-STA-021-03 debts as they stood on each day`() = runBlocking {
        me()
        debts(account("Wallet"))
        assertEquals(listOf(30_000_000L, 25_000_000L, 27_000_000L), listOf("2026-03-05", "2026-03-15", "2026-03-25").map { source.debtsAt(d(it)).lentMinor })
        assertEquals(0L, source.debtsAt(d("2026-02-28")).lentMinor)
    }

    @Test
    fun `AC-STA-021-03 the net worth trend counts the debts of each point`() = runBlocking {
        me()
        debts(account("Wallet"))
        val trend = statistics.netWorthTrend(PeriodOption.THIS_MONTH)
        // Today, March 10: the wallet holds 0 and the receivables are 200,000.00 (Eva's debt does not exist yet).
        assertEquals(20_000_000L, trend.last().second)
        // March 1: Luis owed the whole 300,000.00.
        assertEquals(d("2026-03-01"), trend.first().first.end)
        assertEquals(30_000_000L, trend.first().second)
    }

    @Test
    fun `AC-STA-021-04 a debt in another currency counts at that day's rate`() = runBlocking {
        me()
        val wallet = account("Wallet")
        db.debts().upsert(DebtEntity("d-usd", "lent", "cp-luis", wallet, "USD", 10_000, 10_000, "2026-06-01", "active", null, ms("2026-02-01T15:00:00Z")))
        db.currencies().upsertRates(listOf(ExchangeRateEntity("2026-03-05", "COP", "4000", "test"), ExchangeRateEntity("2026-03-25", "COP", "4200", "test")))
        assertEquals(40_000_000L, source.debtsAt(d("2026-03-05")).lentMinor)
        assertEquals(42_000_000L, source.debtsAt(d("2026-03-25")).lentMinor)
        // Before the first rate the debt is left out, as an account would be.
        assertEquals(0L, source.debtsAt(d("2026-03-01")).lentMinor)
    }
}
