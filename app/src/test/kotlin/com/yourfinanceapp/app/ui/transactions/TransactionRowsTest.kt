package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.ui.home.AmountIn
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.rules.ledger.AccountType
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** What a line of a list says of a transaction, in every currency it touches (FR-TRX-013, FR-CUR-006). The local currency is COP. */
class TransactionRowsTest : DatabaseTest() {
    private lateinit var checking: String
    private lateinit var dollars: String
    private lateinit var euros: String

    @Before
    fun accounts() = runBlocking {
        db.currencies().upsertCurrencies(listOf("COP", "USD", "EUR").map { CurrencyEntity(it, it, it, it, hasRates = true, owned = true, isLocal = it == "COP") })
        db.currencies().upsertRates(listOf(ExchangeRateEntity("2026-03-09", "COP", "4000", "test"), ExchangeRateEntity("2026-03-09", "EUR", "0.8", "test")))
        checking = account("Checking", AccountType.CHECKING)
        dollars = account("Dollars", AccountType.SAVINGS, currency = "USD")
        euros = account("Euros", AccountType.SAVINGS, currency = "EUR")
    }

    private fun row(inAccount: String? = null, t: TransactionEntity): TransactionRow = runBlocking { TransactionRows.of(db, DefaultCategoryNames { it }).of(t, inAccount) }

    private fun expense(account: String, currency: String, minor: Long, original: AmountIn? = null, localRate: String? = null, recordedBy: String? = null) = TransactionEntity(
        id = "t", type = "expense", amountMinor = minor, currency = currency, accountId = account, categoryId = restaurant, paymentMethod = "cash",
        recordedAt = Instant.parse("2026-03-10T15:00:00Z").toEpochMilli(), recordedZone = "America/Bogota",
        originalAmountMinor = original?.minor, originalCurrency = original?.currency, localRate = localRate, recordedBy = recordedBy,
    )

    private fun transfer(from: String, currency: String, minor: Long, to: String, arrived: Long? = null) = TransactionEntity(
        id = "t", type = "transfer", amountMinor = minor, currency = currency, sourceAccountId = from, destinationAccountId = to, destinationAmountMinor = arrived, paymentMethod = "bank_transfer",
        recordedAt = Instant.parse("2026-03-10T15:00:00Z").toEpochMilli(), recordedZone = "America/Bogota",
    )

    @Test
    fun `FR-TRX-013 a line has the category, the account and the amount, and nothing else in the local currency`() {
        val row = row(t = expense(checking, "COP", 1_500))
        assertEquals(listOf<Any?>("Checking", null, 1_500L, "COP"), listOf(row.account, row.toAccount, row.amountMinor, row.currency))
        assertEquals(listOf<Any?>(null, null, null, null), listOf(row.original, row.other, row.worth, row.entered))
    }

    @Test
    fun `AC-TRX-013-05 an amount typed in another currency is kept beside the recorded one`() {
        val row = row(t = expense(checking, "COP", 4_000_000, original = AmountIn(1_000, "USD")))
        assertEquals(AmountIn(1_000, "USD") to null, row.original to row.worth)
        // Typed in the local currency from a foreign account, it is already worth what it says.
        assertNull(row(t = expense(dollars, "USD", 317, original = AmountIn(1_300_000, "COP"))).worth)
        // Neither in the local currency: both, and what it is worth.
        val far = row(t = expense(euros, "EUR", 800, original = AmountIn(1_000, "USD")))
        assertEquals(AmountIn(1_000, "USD") to AmountIn(4_000_000, "COP"), far.original to far.worth)
    }

    @Test
    fun `AC-CUR-006-04 a transaction in another currency is worth what its own rate says, or that of its day`() {
        assertEquals(AmountIn(40_000_000, "COP"), row(t = expense(dollars, "USD", 10_000)).worth)
        assertEquals(AmountIn(41_000_000, "COP"), row(t = expense(dollars, "USD", 10_000, localRate = "4100")).worth)
        // The rate kept with someone else's transaction is to their local currency, not to the user's.
        assertEquals(AmountIn(40_000_000, "COP"), row(t = expense(dollars, "USD", 10_000, localRate = "0.8", recordedBy = "u-luis")).worth)
    }

    @Test
    fun `AC-CUR-006-04 without a rate or a local currency there is no value to show`() = runBlocking {
        val yen = account("Yen", AccountType.SAVINGS, currency = "JPY")
        assertNull(row(t = expense(yen, "JPY", 10_000)).worth)
        db.currencies().setOwned("COP", false)
        db.currencies().setLocal("none")
        assertNull(row(t = expense(dollars, "USD", 10_000)).worth)
    }

    @Test
    fun `AC-TRX-013-06 in the list of an account a transfer is what entered or left that account`() {
        val move = transfer(dollars, "USD", 10_000, checking, arrived = 40_000_000)
        val anywhere = row(t = move)
        assertEquals(listOf<Any?>(10_000L, "USD", AmountIn(40_000_000, "COP"), null), listOf(anywhere.amountMinor, anywhere.currency, anywhere.other, anywhere.entered))
        val left = row(dollars, move)
        assertEquals(listOf<Any?>(10_000L, "USD", AmountIn(40_000_000, "COP"), false), listOf(left.amountMinor, left.currency, left.other, left.entered))
        val entered = row(checking, move)
        assertEquals(listOf<Any?>(40_000_000L, "COP", AmountIn(10_000, "USD"), true), listOf(entered.amountMinor, entered.currency, entered.other, entered.entered))
        // Between accounts of one currency there is a single amount.
        val same = row(checking, transfer(euros, "COP", 500, checking))
        assertEquals(listOf<Any?>(500L, null, true), listOf(same.amountMinor, same.other, same.entered))
        // Neither side in the local currency: what it is worth too.
        assertEquals(AmountIn(40_000_000, "COP"), row(t = transfer(dollars, "USD", 10_000, euros, arrived = 8_000)).worth)
    }
}
