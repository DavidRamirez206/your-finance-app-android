package com.yourfinanceapp.app.e2e

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.auth.ProfileApi
import com.yourfinanceapp.app.auth.ProfileResult
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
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
import com.yourfinanceapp.app.support.RecordingNotifier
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
import okhttp3.OkHttpClient

/**
 * One user's phone: the app's real data layer, with its own database, against a running server. The server
 * runs with `scripts/local-server.sh start --fake`, which takes the caller from a header instead of Firebase.
 */
class Device(private val url: String, private val firstName: String, private val uid: String = "e2e-" + UUID.randomUUID()) {
    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { it.proceed(it.request().newBuilder().header("X-Test-Firebase-Uid", uid).build()) }.build()
    val endpoint = ApiEndpoint(url)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    private val clock = ServerClock(db.sync(), deviceZone = { ZoneId.of("America/Bogota") })
    private val api = ApiClient(http, endpoint, { "local" }, clock)
    private val outbox = Outbox(db.outbox())
    private val names = DefaultCategoryNames { null }
    private val rates = DeviceRates(db)
    val notifier = RecordingNotifier()
    private val downloader = ChangeDownloader(db, HttpChangeFeedApi(api))
    private val uploader = OutboxUploader(db, HttpCommandApi(api), notifier)
    private val online = OnlineCommands(db, HttpCommandApi(api), uploader, clock, { connected }, refresh = { downloader.download() })
    private val refresh: suspend () -> Unit = { downloader.download() }

    /** False: the phone has no connection. */
    var connected = true
    lateinit var userId: String

    val accounts = AccountUseCases(db, outbox, clock, names, online)
    val transactions = TransactionUseCases(db, outbox, clock, names, online)
    val planned = PlannedPaymentUseCases(db, outbox, clock, transactions, online)
    val plans = SharedPlanUseCases(db, online, planned)
    val groups = GroupUseCases(db, online, rates, clock)
    val debts = DebtUseCases(db, outbox, clock)
    val links = LinkedDebtUseCases(db, online, debts)
    val nets = NetDebtUseCases(db, debts, links)
    val pockets = PocketUseCases(db, outbox, clock)
    val goals = GoalUseCases(db, outbox, clock, rates, online)
    val shopping = ShoppingUseCases(db, outbox, clock, online) { connected }
    val people = CounterpartyUseCases(db, outbox, clock, HttpCounterpartyApi(api))
    val social = SocialUseCases(db, HttpSocialApi(api), { connected }, refresh)
    val sharing = SharingUseCases(db, HttpSharingApi(api), { connected }, refresh)

    suspend fun register() {
        userId = assertIs<ProfileResult.Found>(ProfileApi(api).create(firstName, "Prueba", "CO", "COP")).profile.id
        sync()
        check(CurrencyRefresher(db, HttpCurrencyApi(api)).refresh()) { "currencies of $firstName" }
    }

    /** Another phone of the same person, with what the server has of them. */
    suspend fun anotherPhone(): Device = Device(url, firstName, uid).also { it.userId = userId; it.sync() }

    /** What the app does by itself: uploads what waits, in order, and downloads what changed. */
    suspend fun sync() {
        assertEquals(UploadOutcome.DONE, uploader.upload(), "upload of $firstName: ${notifier.rejected} ${notifier.failed}")
        check(downloader.download()) { "download of $firstName" }
    }

    suspend fun account(name: String, balance: Long, type: AccountType = AccountType.CASH): String =
        ok(accounts.create(AccountInput(name = name, description = name, type = type, currency = "COP", color = "#2E7D32", initialBalanceMinor = balance))).also { sync() }

    suspend fun category(type: TransactionType): String = db.ledger().categories().first { it.type == type.code && it.visible }.id

    suspend fun expense(account: String, amount: Long): RuleResult<String> = transactions.record(
        TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = category(TransactionType.EXPENSE), paymentMethod = PaymentMethod.CASH),
    )

    suspend fun balance(account: String): Long = db.ledger().account(account)!!.balanceMinor
}

fun <T> ok(result: RuleResult<T>): T = assertIs<RuleResult.Ok<T>>(result, result.toString()).value

fun <T> done(answer: SocialAnswer<T>): T = assertIs<SocialAnswer.Done<T>>(answer, answer.toString()).value

fun refusal(result: RuleResult<*>): String = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId} ${it.detail}" }

fun refusal(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }
