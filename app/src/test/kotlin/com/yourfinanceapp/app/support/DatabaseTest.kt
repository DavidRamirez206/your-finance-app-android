package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.core.db.upsertCategory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.SyncNotifier
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertIs

/** Answers commands from a script and remembers what was sent. */
class FakeCommandApi : CommandApi {
    val sent = mutableListOf<OutboxEntity>()
    private val script = ArrayDeque<CommandResult>()

    fun willAnswer(vararg results: CommandResult) {
        script.addAll(results)
    }

    override suspend fun send(command: OutboxEntity): CommandResult {
        sent += command
        return script.removeFirstOrNull() ?: CommandResult.Accepted
    }
}

class RecordingNotifier : SyncNotifier {
    val rejected = mutableListOf<Pair<String, String>>()
    val failed = mutableListOf<String>()

    override suspend fun rejected(command: OutboxEntity, ruleId: String, messageKey: String?) {
        rejected += command.type to ruleId
    }

    override suspend fun uploadFailed(command: OutboxEntity) {
        failed += command.type
    }
}

/** Base of the data-layer tests: a real Room database in memory, no network, a clock the test moves. */
@RunWith(RobolectricTestRunner::class)
abstract class DatabaseTest {
    protected lateinit var db: AppDatabase
    protected lateinit var clock: ServerClock
    protected lateinit var accounts: AccountUseCases
    protected lateinit var transactions: TransactionUseCases
    protected var deviceNow: Instant = Instant.parse("2026-03-10T15:00:00Z")

    private lateinit var queries: ExecutorService

    protected val salary = "cat-salary"
    protected val restaurant = "cat-restaurant"
    protected val groceries = "cat-groceries"

    /** Outside the rule of a screen: the database closes when nothing is drawn any more. */
    @get:Rule(order = -2)
    val whileOpen: ExternalResource = object : ExternalResource() {
        override fun before() = open()
        override fun after() = close()
    }

    protected fun open() {
        // As many threads as Room has by itself.
        queries = Executors.newFixedThreadPool(4)
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .setQueryExecutor(queries).allowMainThreadQueries().build()
        clock = ServerClock(db.sync(), { deviceNow }, { ZoneId.of("America/Bogota") })
        accounts = AccountUseCases(db, Outbox(db.outbox()), clock)
        transactions = TransactionUseCases(db, Outbox(db.outbox()), clock)
        runBlocking {
            db.ledger().upsertCategory(CategoryEntity(salary, null, "income", null, "income_salary", icon = "cat_income_salary"))
            db.ledger().upsertCategory(CategoryEntity(restaurant, null, "expense", null, "food_drinks_restaurant", "want", "cat_food_restaurant"))
            db.ledger().upsertCategory(CategoryEntity(groceries, null, "expense", null, "food_drinks_groceries", "need", "cat_food_groceries"))
        }
    }

    /** A query that nobody waits for any more ends before the database closes. */
    protected fun close() {
        queries.shutdown()
        queries.awaitTermination(5, TimeUnit.SECONDS)
        db.close()
    }

    /** Moves the device clock forward, as time passes between two actions of the user. */
    protected fun later(seconds: Long = 60) {
        deviceNow = deviceNow.plusSeconds(seconds)
    }

    protected fun <T> ok(result: RuleResult<T>): T = assertIs<RuleResult.Ok<T>>(result, result.toString()).value

    protected fun rule(result: RuleResult<*>): String = assertIs<RuleResult.Rejected>(result).violation.ruleId

    protected fun account(name: String, type: AccountType = AccountType.CASH, balance: Long = 0, currency: String = "COP"): String = runBlocking {
        ok(accounts.create(AccountInput(name = name, description = name, type = type, currency = currency, color = "#2E7D32", initialBalanceMinor = balance)))
    }

    protected fun visa(limit: Long = 200_000_000, balance: Long = 0): String = runBlocking {
        ok(
            accounts.create(
                AccountInput(
                    name = "Visa", description = "Visa", type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32",
                    initialBalanceMinor = balance, creditLimitMinor = limit, interestRate = BigDecimal("24.00"), rateType = RateType.NAMV,
                ),
            ),
        )
    }

    /** [card], whose installments go down, as those of every card did before DEC-295. */
    protected fun goesDown(card: String): String = card.also { id ->
        runBlocking { db.ledger().updateAccount(db.ledger().account(id)!!.with(CardCharging(PlanMethod.CONSTANT_PRINCIPAL))) }
    }

    protected fun tag(name: String): String = "tag-$name".also { id ->
        runBlocking { db.ledger().upsertTag(TagEntity(id, name, name.lowercase(), "#2E7D32")) }
    }

    protected fun balance(accountId: String): Long = runBlocking { db.ledger().account(accountId)!!.balanceMinor }

    protected fun outbox(): List<OutboxEntity> = runBlocking { db.outbox().all() }
}
