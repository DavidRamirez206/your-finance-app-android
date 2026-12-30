package com.yourfinanceapp.app.e2e

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.auth.ProfileApi
import com.yourfinanceapp.app.auth.ProfileResult
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.cards.domain.CardUseCases
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.ResourceCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.OutboxEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.HttpChangeFeedApi
import com.yourfinanceapp.app.core.sync.HttpCommandApi
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.counterparties.data.HttpCounterpartyApi
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.currencies.data.HttpCurrencyApi
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases
import com.yourfinanceapp.app.debts.domain.NetDebtUseCases
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import com.yourfinanceapp.app.sharing.data.HttpSharingApi
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.social.data.HttpSocialApi
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.domain.SocialUseCases
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.support.RecordingNotifier
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.ZoneId
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient

/**
 * One user's phone: the app's real data layer, with its own database, against a running server. The server
 * runs with `scripts/local-server.sh start --fake`, which takes the caller from a header instead of Firebase.
 */
class Device(private val url: String, private val firstName: String, uid: String = "e2e-" + UUID.randomUUID()) {
    /** Who is signed in on the phone; null once the session ended. */
    var uid: String? = uid
    /** How many of the next answers never arrive, although the server did what was asked. */
    var answersLost = 0
    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val answer = chain.proceed(chain.request().newBuilder().apply { this@Device.uid?.let { header("X-Test-Firebase-Uid", it) } }.build())
        if (answersLost > 0) { answersLost--; answer.close(); throw java.io.IOException("the answer was lost") }
        answer
    }.build()
    val endpoint = ApiEndpoint(url)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    /** How long ago the user is recording: what waits for a connection keeps its own time. */
    var behind: java.time.Duration = java.time.Duration.ZERO

    private val clock = ServerClock(db.sync(), { java.time.Instant.now().minus(behind) }, deviceZone = { ZoneId.of("America/Bogota") })
    private val api = ApiClient(http, endpoint, { "local" }, clock)
    private val outbox = Outbox(db.outbox())
    private val names = ResourceCategoryNames(ApplicationProvider.getApplicationContext()) { "en" }
    private val rates = DeviceRates(db)
    val notifier = RecordingNotifier()
    private val downloader = ChangeDownloader(db, HttpChangeFeedApi(api))
    private var lastAnswer = ""
    private val uploader = OutboxUploader(db, object : CommandApi {
        override suspend fun send(command: OutboxEntity) = HttpCommandApi(api).send(command).also { if (it != CommandResult.Accepted) lastAnswer = "${command.type} $it" }
    }, notifier)
    private val online = OnlineCommands(db, HttpCommandApi(api), uploader, clock, { connected }, refresh = { downloader.download() })
    private val refresh: suspend () -> Unit = { downloader.download() }

    /** False: the phone has no connection. */
    var connected = true
    lateinit var userId: String

    val accounts = AccountUseCases(db, outbox, clock, names, online)
    val cardDebts = CardDebtUseCases(db, outbox, clock, names)
    val transactions = TransactionUseCases(db, outbox, clock, names, online)
    val planned = PlannedPaymentUseCases(db, outbox, clock, transactions, online)
    val plans = SharedPlanUseCases(db, online, planned)
    val groups = GroupUseCases(db, online, rates, clock)
    val split = com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases(db, outbox, clock, groups)
    val debts = DebtUseCases(db, outbox, clock)
    val links = LinkedDebtUseCases(db, online, debts)
    val nets = NetDebtUseCases(db, debts, links)
    val pockets = PocketUseCases(db, outbox, clock)
    val goals = GoalUseCases(db, outbox, clock, rates, online)
    val currencies = CurrencyUseCases(db, HttpCommandApi(api), CurrencyRefresher(db, HttpCurrencyApi(api)), clock)
    val cards = CardUseCases(db, outbox, clock, planned)
    val tags = TagUseCases(db, outbox, clock)
    val categories = CategoryUseCases(db, outbox, clock, names)
    val budgets = BudgetUseCases(db, outbox, clock, rates, StatisticsSource(db, rates, clock))
    val shopping = ShoppingUseCases(db, outbox, clock, online) { connected }
    private val source = StatisticsSource(db, rates, clock)
    val home = com.yourfinanceapp.app.home.domain.HomeUseCases(db, outbox, clock, source, com.yourfinanceapp.app.statistics.domain.StatisticsUseCases(source))
    val settings = com.yourfinanceapp.app.settings.domain.SettingsUseCases(db, outbox, clock, com.yourfinanceapp.app.settings.domain.AppLanguage(), names)
    val notices = com.yourfinanceapp.app.notifications.domain.NotificationUseCases(db, outbox, clock)
    val warranties = com.yourfinanceapp.app.warranties.domain.WarrantyUseCases(db, clock)
    val people = CounterpartyUseCases(db, outbox, clock, HttpCounterpartyApi(api))
    val social = SocialUseCases(db, HttpSocialApi(api), { connected }, refresh)
    val sharing = SharingUseCases(db, HttpSharingApi(api), { connected }, refresh)
    val challenges = com.yourfinanceapp.app.goals.domain.ChallengeUseCases(db, online, sharing, clock)

    suspend fun register() {
        userId = assertIs<ProfileResult.Found>(ProfileApi(api).create(firstName, "Prueba", "CO", "COP")).profile.id
        sync()
        check(CurrencyRefresher(db, HttpCurrencyApi(api)).refresh()) { "currencies of $firstName" }
    }

    /** Another phone of the same person, with what the server has of them; [rates] only when it is going to be used. */
    suspend fun anotherPhone(rates: Boolean = true): Device = Device(url, firstName, uid!!).also {
        it.userId = userId
        it.sync()
        if (rates) check(CurrencyRefresher(it.db, HttpCurrencyApi(it.api)).refresh()) { "currencies of the other phone" }
    }

    /** What the app does by itself: uploads what waits, in order, and downloads what changed. */
    suspend fun sync() {
        assertEquals(UploadOutcome.DONE, uploader.upload(), "upload of $firstName: $lastAnswer")
        check(downloader.download()) { "download of $firstName" }
    }

    /** One try of uploading what waits. */
    suspend fun upload(): UploadOutcome = uploader.upload()

    /** The notices the person chose, as the app reads them when it opens. */
    suspend fun readNotices() = db.notifications().savePreferences(com.yourfinanceapp.app.notifications.data.HttpNotificationApi(api).preferences()!!)

    /**
     * What the user does when the server refuses changes: gives up each one, with those the app says go with it
     * (DEC-286), and goes on. The changes refused, each with what went with it.
     */
    suspend fun settle(): List<String> = buildList {
        while (uploader.upload() != UploadOutcome.DONE) {
            val head = db.outbox().head()!!
            val dependents = uploader.givenUpWith(head.position)!!
            add("${head.type} ${head.failureRuleId}" + if (dependents.isEmpty()) "" else " with ${dependents.map { it.type }}")
            check(uploader.discard(head.position, dependents.map { it.position })) { "$firstName could not give up ${head.type}" }
        }
        check(downloader.download()) { "download of $firstName" }
    }

    /**
     * What the server answers to a change the app would never send: the command of [allowed], which is not done, with other
     * data in it.
     */
    suspend fun forged(allowed: suspend () -> RuleResult<*>, changed: Map<String, JsonElement>): CommandResult {
        lateinit var command: OutboxEntity
        db.dryRun { allowed().also { ok(it); command = db.outbox().all().last() } }
        val payload = Json.parseToJsonElement(command.payload).jsonObject
        check(payload.keys.containsAll(changed.keys)) { "${command.type} has $payload" }
        return HttpCommandApi(api).send(command.copy(commandId = UUID.randomUUID().toString(), payload = JsonObject(payload + changed).toString()))
    }

    /** What the server refuses now and what would go with it, without giving anything up. */
    suspend fun refused(): String {
        assertEquals(UploadOutcome.BLOCKED, uploader.upload())
        val head = db.outbox().head()!!
        return "${head.type} ${head.failureRuleId} with ${uploader.givenUpWith(head.position)!!.map { it.type }}"
    }

    suspend fun account(name: String, balance: Long, type: AccountType = AccountType.CASH): String =
        ok(accounts.create(AccountInput(name = name, description = name, type = type, currency = "COP", color = "#2E7D32", initialBalanceMinor = balance))).also { sync() }

    suspend fun category(type: TransactionType): String = db.ledger().categories().first { it.type == type.code && it.visible }.id

    suspend fun expense(account: String, amount: Long): RuleResult<String> = transactions.record(
        TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = category(TransactionType.EXPENSE), paymentMethod = PaymentMethod.CASH),
    )

    /** What the phone holds: each table with its rows, without what belongs to the phone or to the synchronization itself. */
    fun holds(): Map<String, Map<String, String>> {
        val sql = db.openHelper.readableDatabase
        val tables = sql.query("select name from sqlite_master where type = 'table'").use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        val shown = sql.query("select id from `transaction` where not deleted order by happenedAt desc, recordedAt desc, recordSeq desc").use { c -> buildMap { while (c.moveToNext()) put("$size.place", c.getString(0)) } }
        return mapOf("history" to shown) + tables.filter { it !in OWN_TABLES && !it.startsWith("sqlite") && !it.startsWith("room") && !it.startsWith("android") }.associateWith { table ->
            sql.query("select * from `$table`" + if (table == "account_entry") " where not deleted" else "").use { c ->
                buildMap {
                    while (c.moveToNext()) for (i in 0 until c.columnCount) {
                        val column = c.getColumnName(i)
                        if (column !in OWN_COLUMNS && (column != "id" || table != "debt_due_date_change")) put("${key(c)}.$column", (if (c.isNull(i)) null else c.getString(i)).toString())
                    }
                }
            }
        }
    }

    /** The id of a row, or all of it in the tables that join two others. */
    private fun key(row: android.database.Cursor): String = KEYS.map { it.map(row::getColumnIndex) }.firstOrNull { it.all { i -> i >= 0 } }?.joinToString("/") { row.getString(it).orEmpty() }
        ?: row.getColumnIndex("id").takeIf { it >= 0 }?.let(row::getString)
        ?: (0 until row.columnCount).filter { row.getColumnName(it) !in OWN_COLUMNS }.joinToString("/") { row.getString(it).orEmpty() }

    suspend fun balance(account: String): Long = db.ledger().account(account)!!.balanceMinor
}

private val OWN_TABLES = setOf("outbox", "sync_state", "currency", "exchange_rate", "notification")
/** What tells a row from another when its id is not the same in both: a step of a balance, a change of a due date. */
private val KEYS = listOf(listOf("transactionId", "accountId", "sequence"), listOf("debtId", "newDueDate"))
private val OWN_COLUMNS = setOf("version", "syncState", "generation", "recordSeq")

fun <T> ok(result: RuleResult<T>): T = assertIs<RuleResult.Ok<T>>(result, result.toString()).value

fun <T> done(answer: SocialAnswer<T>): T = assertIs<SocialAnswer.Done<T>>(answer, answer.toString()).value

fun refusal(result: RuleResult<*>): String = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId} ${it.detail}" }

fun refusal(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }
