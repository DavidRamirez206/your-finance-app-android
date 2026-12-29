package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before

/**
 * Two phones of the same person. The first works alone and shows its own result at once; [mirrored] checks that a
 * real server reached the same one, and that the other phone receives all of it. It runs only with `YFA_E2E_URL`.
 */
abstract class MirroredTest {
    protected val url = System.getenv("YFA_E2E_URL").orEmpty()
    protected lateinit var ana: Device
    protected lateinit var tablet: Device
    /** True: the phone has no connection until everything is done, and only then does the other one know. */
    protected open val offline = false
    private var waiting: Device? = null
    protected val today = LocalDate.now(java.time.ZoneId.of("America/Bogota"))

    @Before
    fun phones(): Unit = runBlocking {
        assumeTrue("YFA_E2E_URL is not set", url.isNotBlank())
        ana = Device(url, "Ana").also { it.register() }
        val other = ana.anotherPhone()
        // Meanwhile what the test looks at is the phone that worked.
        if (offline) waiting = other
        tablet = if (offline) ana else other
    }

    @After
    fun close(): Unit = runBlocking {
        waiting?.let {
            tablet = it
            waiting = null
            reached("everything at once")
        }
        phones.forEach { it.db.close() }
        assertEquals(emptyList(), found)
    }

    private val phones get() = listOfNotNull(if (::ana.isInitialized) ana else null, if (::tablet.isInitialized) tablet else null)

    protected val found = mutableListOf<String>()
    /** Each difference is told once, by the step that brought it. */
    private val seen = mutableSetOf<String>()

    /** What differs between two phones, one line for each value; 10 and 10.00 are the same. */
    protected fun compare(step: String, one: Map<String, Map<String, String>>, other: Map<String, Map<String, String>>, except: Set<String> = emptySet()) = (one.keys - except).forEach { table ->
        val a = one.getValue(table); val b = other.getValue(table)
        fun number(value: String?) = value?.toBigDecimalOrNull()?.stripTrailingZeros()
        fun same(x: String?, y: String?) = x == y || (number(x) != null && number(x) == number(y))
        (a.keys + b.keys).filter { it.substringAfterLast('.') !in except && !same(a[it], b[it]) }.forEach { if (seen.add("$table $it")) found += "$step | $table ${it.takeLast(45)}: ${a[it]} / ${b[it]}" }
    }

    /** What the phone did alone is what the server answers, and it all reaches the other phone. */
    protected suspend fun mirrored(step: String, except: Set<String> = emptySet()) {
        if (waiting == null) reached(step, except)
    }

    private suspend fun reached(step: String, except: Set<String> = emptySet()) {
        val alone = ana.holds()
        ana.sync()
        val answered = ana.holds()
        // The server dates what it receives, values it in the local currency and says who owns what can be shared.
        compare("$step (server)", alone, answered, except = setOf("updatedAt", "localRate", "membership") + except)
        tablet.sync()
        compare("$step (other phone)", answered, tablet.holds(), except)
    }

    protected suspend fun open(name: String, balance: Long, type: AccountType = AccountType.SAVINGS): String =
        ok(ana.accounts.create(AccountInput(name = name, description = name, type = type, currency = "COP", color = "#2E7D32", initialBalanceMinor = balance)))

    protected suspend fun card(owed: Long = 0): String = ok(ana.accounts.create(AccountInput(
        name = "Gold", description = "Gold", type = AccountType.CREDIT_CARD, currency = "COP", color = "#1A2B3C", initialBalanceMinor = -owed, creditLimitMinor = 5_000_000_00,
        interestRate = BigDecimal("2.1594"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.2001"), cutoffDay = 15, paymentDay = 2)))

    protected suspend fun movement(type: TransactionType, account: String, amount: Long, method: PaymentMethod = PaymentMethod.CASH, change: (TransactionInput) -> TransactionInput = { it }) =
        TransactionInput(type = type, amountMinor = amount, accountId = account, categoryId = ana.category(type), paymentMethod = method).let(change)

    protected suspend fun pending(plan: String) = ana.db.plans().occurrencesOf(plan).filter { it.state == "pending" }
}
