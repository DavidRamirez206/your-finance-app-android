package com.yourfinanceapp.app.support

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertTrue
import com.yourfinanceapp.app.accounts.data.JointAccountApi
import com.yourfinanceapp.app.accounts.data.MemberAlerts
import com.yourfinanceapp.app.accounts.domain.JointAccountUseCases
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.cards.domain.CardUseCases
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.currencies.data.CurrencyApi
import com.yourfinanceapp.app.currencies.data.CurrencySnapshot
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases
import com.yourfinanceapp.app.debts.domain.NetDebtUseCases
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.home.domain.FirstSteps
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.sharing.data.SharingApi
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.statistics.domain.AdviceUseCases
import com.yourfinanceapp.app.statistics.domain.HiddenAdvice
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.streaks.data.StreakApi
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.HistoryFilterState
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.ui.accounts.AccountDetailViewModel
import com.yourfinanceapp.app.ui.accounts.CardsViewModel
import com.yourfinanceapp.app.ui.accounts.EditAccountViewModel
import com.yourfinanceapp.app.ui.accounts.PocketsViewModel
import com.yourfinanceapp.app.ui.catalog.ContactLinkViewModel
import com.yourfinanceapp.app.ui.catalog.NewCategoryViewModel
import com.yourfinanceapp.app.ui.catalog.NewPersonViewModel
import com.yourfinanceapp.app.ui.catalog.NewTagViewModel
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Navigator
import com.yourfinanceapp.app.ui.common.Notice
import com.yourfinanceapp.app.ui.components.CurrencyPickerViewModel
import com.yourfinanceapp.app.ui.currencies.LocalRates
import com.yourfinanceapp.app.ui.currencies.RateSource
import com.yourfinanceapp.app.ui.debts.DebtDetailViewModel
import com.yourfinanceapp.app.ui.debts.DebtsViewModel
import com.yourfinanceapp.app.ui.debts.LinkedDebtsViewModel
import com.yourfinanceapp.app.ui.debts.NewDebtViewModel
import com.yourfinanceapp.app.ui.debts.SplitSharesViewModel
import com.yourfinanceapp.app.ui.debts.SplitWithFriendsViewModel
import com.yourfinanceapp.app.ui.groups.GroupViewModel
import com.yourfinanceapp.app.ui.groups.GroupsViewModel
import com.yourfinanceapp.app.ui.home.HomeViewModel
import com.yourfinanceapp.app.ui.planned.EditPlannedViewModel
import com.yourfinanceapp.app.ui.planned.PlannedDetailViewModel
import com.yourfinanceapp.app.ui.planned.SharedPlanViewModel
import com.yourfinanceapp.app.ui.planning.EditBudgetViewModel
import com.yourfinanceapp.app.ui.planning.EditGoalViewModel
import com.yourfinanceapp.app.ui.settings.RatesViewModel
import com.yourfinanceapp.app.ui.sharing.PeopleViewModel
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shopping.ShoppingViewModel
import com.yourfinanceapp.app.ui.statistics.DetailedFlowChoice
import com.yourfinanceapp.app.ui.statistics.StatCardLoader
import com.yourfinanceapp.app.ui.statistics.StatisticsViewModel
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.HistoryViewModel
import com.yourfinanceapp.app.ui.transactions.NewTransactionViewModel
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Rule
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Where the screen of a test is drawn: at once, as Compose does it by default, but what another thread brings, a query of the
 * database, waits for the main one, as in a phone. The default draws the screen in that other thread. Compose only takes a
 * [TestDispatcher], whose constructor is not public.
 */
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
private class OnMain(override val scheduler: TestCoroutineScheduler = TestCoroutineScheduler()) : TestDispatcher() {
    private val queue = StandardTestDispatcher(scheduler)
    override fun isDispatchNeeded(context: CoroutineContext) = Looper.myLooper() != Looper.getMainLooper()
    override fun dispatch(context: CoroutineContext, block: Runnable) = queue.dispatch(context, block)
}

private val BOGOTA: java.time.ZoneId = java.time.ZoneId.of("America/Bogota")

/**
 * Whole journeys of the shared screens: the wired screen, its view model and the use cases over a real
 * database. Only the server is played, by [api], [sharingApi] and [contactAnswer].
 */
@Config(qualifiers = "w411dp-h891dp")
abstract class RouteTest : SharedThingsTest() {
    @get:Rule
    val compose = createComposeRule(OnMain())

    /** What the user was told: the text and whether it was an error. */
    protected val notices = mutableListOf<Pair<Int, Boolean>>()
    /** What the last notice offers to take back. */
    protected var undo: (suspend () -> Pair<Int, Boolean>)? = null

    /** What filled the last message, such as the name of what uses a currency. */
    protected var named = emptyList<String>()
    protected val opened = mutableListOf<Route>()
    protected var backs = 0

    protected class PlayedSharing : SharingApi {
        val calls = mutableListOf<String>()
        var refusal: SocialAnswer.Refused? = null
        private fun <T> answer(call: String, value: T): SocialAnswer<T> { calls += call; return refusal ?: SocialAnswer.Done(value) }
        override suspend fun invite(kind: String, thingId: String, userIds: List<String>) = answer("invite $kind $thingId $userIds", userIds)
        override suspend fun answer(invitationId: String, accept: Boolean) = answer("answer $invitationId $accept", Unit)
        override suspend fun cancel(invitationId: String) = answer("cancel $invitationId", Unit)
        override suspend fun leave(kind: String, thingId: String) = answer("leave $kind $thingId", Unit)
        override suspend fun remove(kind: String, thingId: String, userId: String) = answer("remove $kind $thingId $userId", Unit)
    }

    /** The friends area of the server: who is found and how the user stands with them; [problem] answers every call while there is one. */
    protected class PlayedSocial : com.yourfinanceapp.app.social.data.SocialApi {
        val calls = mutableListOf<String>()
        var problem: SocialAnswer<Nothing>? = null
        var pages: List<List<com.yourfinanceapp.app.social.data.PublicProfile>> = emptyList()
        var relation = "none"
        fun person(id: String, first: String) = com.yourfinanceapp.app.social.data.PublicProfile(id, "${first.lowercase()}.x", first, "Gómez", "avatar_fox", null)
        private fun <T> answer(call: String, value: T): SocialAnswer<T> { calls += call; return problem ?: SocialAnswer.Done(value) }
        override suspend fun search(query: String, page: Int) = answer("search $query $page", com.yourfinanceapp.app.social.data.UserPage(pages.getOrElse(page) { emptyList() }, page < pages.size - 1))
        override suspend fun profile(userId: String) = answer("profile $userId", com.yourfinanceapp.app.social.data.ProfileView(person(userId, "Luis"), relation, "req-1"))
        override suspend fun sendRequest(userId: String) = answer("send $userId", "req-1").also { if (problem == null) relation = "request_sent" }
        override suspend fun answer(requestId: String, accept: Boolean) = answer("answer $requestId $accept", Unit)
        override suspend fun cancel(requestId: String) = answer("cancel $requestId", Unit)
        override suspend fun unfriend(userId: String) = answer("unfriend $userId", Unit)
        override suspend fun block(userId: String) = answer("block $userId", Unit)
        override suspend fun unblock(userId: String) = answer("unblock $userId", Unit)
        override suspend fun report(userId: String, reason: String, text: String?) = answer("report $userId $reason", Unit)
    }

    protected val socialApi = PlayedSocial()
    private val friends by lazy { com.yourfinanceapp.app.social.domain.SocialUseCases(db, socialApi, { isOnline }) { } }

    protected val sharingApi = PlayedSharing()
    protected val alertsSent = mutableListOf<Pair<String, MemberAlerts>>()
    protected var contactAnswer: LinkAnswer = LinkAnswer.Linked("luis.x")

    protected val groups by lazy { GroupUseCases(db, online, DeviceRates(db), clock) }
    protected val shared by lazy { com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases(db, Outbox(db.outbox()), clock, groups) }
    protected val names = DefaultCategoryNames { it }
    private val http by lazy { ApiClient(OkHttpClient(), ApiEndpoint("http://localhost"), { null }, clock) }
    protected val people by lazy { CounterpartyUseCases(db, Outbox(db.outbox()), clock, CounterpartyApi { _, _ -> contactAnswer }) }
    protected val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions, online) }
    protected val cards by lazy { CardUseCases(db, Outbox(db.outbox()), clock, planned) }
    protected val pockets by lazy { PocketUseCases(db, Outbox(db.outbox()), clock) }
    protected val shopping by lazy { ShoppingUseCases(db, Outbox(db.outbox()), clock, online) { isOnline } }
    protected val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), online) }
    protected val challenges by lazy { com.yourfinanceapp.app.goals.domain.ChallengeUseCases(db, online, com.yourfinanceapp.app.sharing.domain.SharingUseCases(db, sharingApi, { isOnline }) { }, clock) }
    protected val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), source) }
    private val plans by lazy { SharedPlanUseCases(db, online, planned) }

    protected val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val linkedDebts by lazy { LinkedDebtUseCases(db, online, debts) }
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val statistics by lazy { StatisticsUseCases(source) }
    private val widgets by lazy {
        val nothing = object : com.yourfinanceapp.app.settings.domain.SecretStore {
            override fun get(key: String): ByteArray? = null
            override fun put(key: String, value: ByteArray) = Unit
            override fun remove(key: String) = Unit
        }
        com.yourfinanceapp.app.widget.MoneyWidgets(ApplicationProvider.getApplicationContext(), db, statistics, budgets, goals, planned, com.yourfinanceapp.app.settings.domain.DeviceLock(nothing, { false }))
    }
    protected val advisor by lazy { AdviceUseCases(source, statistics, budgets, HiddenAdvice(ApplicationProvider.getApplicationContext())) }

    /** What the device remembers of the detailed cash flow; each reader is a new opening of the app. */
    protected fun choice() = DetailedFlowChoice(ApplicationProvider.getApplicationContext())
    protected val categories by lazy { CategoryUseCases(db, Outbox(db.outbox()), clock, names) }

    /** What the server answers when it is asked for the currencies and their rates; null while it cannot be reached. */
    protected var snapshot: CurrencySnapshot? = null
    /** Whether the provider of the rates answers the server (DEC-200). */
    protected var providerAnswers = true
    protected var localCurrency = "COP"
    private val refresher by lazy {
        CurrencyRefresher(db, object : CurrencyApi {
            override suspend fun currencies(ratesSince: String?) = snapshot
            override suspend fun refreshRates() = providerAnswers
        })
    }
    protected val cardDebts by lazy { com.yourfinanceapp.app.accounts.domain.CardDebtUseCases(db, Outbox(db.outbox()), clock, names) }
    private val currencies by lazy { CurrencyUseCases(db, api, refresher, clock) { refreshes++ } }

    /** Currencies of the user besides the local one, with their rate of today in units per USD; null leaves one without any. */
    protected fun currencies(vararg unitsPerUsd: Pair<String, String?>, owned: Boolean = true) = runBlocking {
        db.currencies().upsertCurrencies(unitsPerUsd.filter { it.first != localCurrency }.map { (code, _) -> CurrencyEntity(code, code, "$code name", "Nombre de $code", hasRates = true, owned = owned, isLocal = false) })
        db.currencies().upsertRates(unitsPerUsd.mapNotNull { (code, units) -> units?.let { ExchangeRateEntity(LocalDate.now().toString(), code, it, "test") } })
    }

    private fun model(type: Class<*>): ViewModel = when (type) {
        com.yourfinanceapp.app.ui.settings.WidgetsViewModel::class.java -> com.yourfinanceapp.app.ui.settings.WidgetsViewModel(widgets)
        CurrencyPickerViewModel::class.java -> CurrencyPickerViewModel(db, currencies)
        RatesViewModel::class.java -> RatesViewModel(db, refresher, currencies)
        PlannedDetailViewModel::class.java -> PlannedDetailViewModel(db, planned, names)
        GroupViewModel::class.java -> GroupViewModel(db, groups, names)
        GroupsViewModel::class.java -> GroupsViewModel(groups)
        PeopleViewModel::class.java -> PeopleViewModel(
            db, SharingUseCases(db, sharingApi, { isOnline }) { refreshes++ },
            JointAccountUseCases(db, online, JointAccountApi { id, alerts -> alertsSent += id to alerts; SocialAnswer.Done(Unit) }, { isOnline }) { refreshes++ },
            shopping, http,
        )
        ContactLinkViewModel::class.java -> ContactLinkViewModel(db, people)
        LinkedDebtsViewModel::class.java -> LinkedDebtsViewModel(db, linkedDebts)
        ShoppingViewModel::class.java -> ShoppingViewModel(db, shopping)
        EditGoalViewModel::class.java -> EditGoalViewModel(db, goals)
        EditPlannedViewModel::class.java -> EditPlannedViewModel(db, planned, names, categories)
        com.yourfinanceapp.app.ui.planned.PlannedListViewModel::class.java -> com.yourfinanceapp.app.ui.planned.PlannedListViewModel(db, planned)
        EditAccountViewModel::class.java -> EditAccountViewModel(db, accounts, cards, cardDebts)
        AccountDetailViewModel::class.java -> AccountDetailViewModel(db, accounts, names, transactions, cardDebts)
        CardsViewModel::class.java -> CardsViewModel(db, cards)
        com.yourfinanceapp.app.ui.accounts.CardChargingViewModel::class.java -> com.yourfinanceapp.app.ui.accounts.CardChargingViewModel(db, accounts)
        com.yourfinanceapp.app.ui.accounts.CardPurchasesViewModel::class.java -> com.yourfinanceapp.app.ui.accounts.CardPurchasesViewModel(db, accounts, names, cardDebts)
        com.yourfinanceapp.app.ui.accounts.PayCardViewModel::class.java -> com.yourfinanceapp.app.ui.accounts.PayCardViewModel(db, accounts, transactions, names)
        com.yourfinanceapp.app.ui.accounts.CardDebtViewModel::class.java -> com.yourfinanceapp.app.ui.accounts.CardDebtViewModel(cardDebts)
        PocketsViewModel::class.java -> PocketsViewModel(db, pockets)
        NewPersonViewModel::class.java -> NewPersonViewModel(people)
        NewTagViewModel::class.java -> NewTagViewModel(TagUseCases(db, Outbox(db.outbox()), clock))
        NewCategoryViewModel::class.java -> NewCategoryViewModel(categories)
        NewTransactionViewModel::class.java -> NewTransactionViewModel(db, transactions, names, categories, shopping, accounts)
        com.yourfinanceapp.app.ui.planning.BudgetsViewModel::class.java -> com.yourfinanceapp.app.ui.planning.BudgetsViewModel(db, budgets)
        com.yourfinanceapp.app.ui.planning.ChallengesViewModel::class.java -> com.yourfinanceapp.app.ui.planning.ChallengesViewModel(db, challenges, goals, http)
        com.yourfinanceapp.app.ui.planning.GoalsViewModel::class.java -> com.yourfinanceapp.app.ui.planning.GoalsViewModel(db, goals)
        EditBudgetViewModel::class.java -> EditBudgetViewModel(db, budgets, names, categories)
        HistoryViewModel::class.java -> HistoryViewModel(db, TransactionHistory(db, { BOGOTA }, { deviceNow.atZone(BOGOTA).toLocalDate() }), HistoryFilterState(), transactions, names, debts, categories, shared, cardDebts)
        DebtsViewModel::class.java -> DebtsViewModel(db, debts, linkedDebts, names, categories, NetDebtUseCases(db, debts, linkedDebts))
        DebtDetailViewModel::class.java -> DebtDetailViewModel(db, debts, shared, names, categories)
        NewDebtViewModel::class.java -> NewDebtViewModel(db, debts, people, names, categories, linkedDebts, advisor)
        SplitWithFriendsViewModel::class.java -> SplitWithFriendsViewModel(db, shared, http)
        SplitSharesViewModel::class.java -> SplitSharesViewModel(db, groups, names, categories)
        HomeViewModel::class.java -> HomeViewModel(
            db, HomeUseCases(db, Outbox(db.outbox()), clock, source, statistics), names, statistics, StatCardLoader(db, statistics, names),
            // Nobody asks the server for the streak here.
            StreakReporter(unanswered(), { false }, { null }, { false }), advisor,
            FirstSteps(ApplicationProvider.getApplicationContext(), db), choice(),
        )
        StatisticsViewModel::class.java -> StatisticsViewModel(db, StatCardLoader(db, statistics, names), statistics, HomeUseCases(db, Outbox(db.outbox()), clock, source, statistics), choice(),
            SettingsUseCases(db, Outbox(db.outbox()), clock, AppLanguage(), names), advisor)
        com.yourfinanceapp.app.ui.social.FriendsViewModel::class.java ->
            com.yourfinanceapp.app.ui.social.FriendsViewModel(friends, com.yourfinanceapp.app.sharing.domain.SharingUseCases(db, sharingApi, { isOnline }) { }, http)
        com.yourfinanceapp.app.ui.social.UserProfileViewModel::class.java -> com.yourfinanceapp.app.ui.social.UserProfileViewModel(friends, db, http)
        SharedPlanViewModel::class.java -> SharedPlanViewModel(db, plans, names, categories)
        else -> error("no model for ${type.name}")
    }

    private fun unanswered(): StreakApi = java.lang.reflect.Proxy.newProxyInstance(StreakApi::class.java.classLoader, arrayOf(StreakApi::class.java)) { _, method, _ -> error("${method.name} is not asked") } as StreakApi

    private val models = mutableListOf<ViewModel>()
    private val owner = object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
        override val viewModelStore = ViewModelStore()
        override val defaultViewModelProviderFactory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = (model(modelClass) as T).also { models += it }
        }
    }

    /** The view models of the screen stop reading, as when it is left in the app: a cancelled query may still be going on. */
    @After
    fun leave() {
        val running = models.map { it.viewModelScope.coroutineContext.job }
        owner.viewModelStore.clear()
        val limit = System.nanoTime() + 5_000_000_000
        while (running.any { !it.isCompleted } && System.nanoTime() < limit) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
    }

    private val navigator = object : Navigator {
        override fun open(route: Route) { opened += route }
        override fun back() { backs++ }
    }

    protected fun show(hide: Boolean = false, body: @Composable () -> Unit) = compose.setContent { Framed(hide, body) }

    /** Like [show]; the answer closes the app in the background and brings it back, as Android does when it needs memory. */
    protected fun showRestorable(body: @Composable () -> Unit): () -> Unit {
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        tester.setContent { Framed(hide = false, body) }
        return { tester.emulateSavedInstanceStateRestore(); compose.waitForIdle() }
    }

    @Composable
    private fun Framed(hide: Boolean, body: @Composable () -> Unit) {
        Localized("en") {
            CompositionLocalProvider(
                LocalViewModelStoreOwner provides owner, LocalNavigator provides navigator, LocalNotice provides object : Notice {
                    override fun show(text: Int, error: Boolean, values: List<String>) { named = values; undo = null; notices += text to error }
                    override fun undoable(text: Int, undo: suspend () -> Pair<Int, Boolean>) { show(text, false); this@RouteTest.undo = undo }
                },
                LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, localCurrency, "en"), LocalRates provides RateSource(DeviceRates(db)::observe),
            ) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { Column { body() } } }
        }
    }

    /** The name of a text, so a failure can be read. */
    private fun nameOf(text: Int): String = ApplicationProvider.getApplicationContext<android.content.Context>().resources.getResourceEntryName(text)

    protected fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Whether [text] is anywhere on the screen, dialogs and sheets included. */
    protected fun shown(text: String, substring: Boolean = false) = compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    protected fun waitFor(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(20_000) {
            ShadowLooper.idleMainLooper()
            condition()
        }
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("$what did not happen; told ${notices.map { nameOf(it.first) }}, sent ${api.types()}", e)
    }

    protected fun node(tag: String): SemanticsNodeInteraction {
        waitFor("'$tag'") { exists(tag) }
        return compose.onNodeWithTag(tag, useUnmergedTree = true)
    }

    protected fun tap(tag: String) {
        node(tag).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    protected fun type(tag: String, text: String) {
        node(tag)
        compose.onNode(hasSetTextAction() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))), useUnmergedTree = true).performTextReplacement(text)
        compose.waitForIdle()
    }

    /** Writes an amount with the calculator of the app; `,` is the decimal separator. */
    protected fun amount(tag: String, digits: String) {
        tap(tag)
        tap("calc-C")
        digits.forEach { tap("calc-$it") }
        tap("amount-save")
    }

    /** Brings [tag] into the lazy list [list]. */
    protected fun reach(list: String, tag: String) {
        node(list)
        waitFor("'$tag' in '$list'") { runCatching { compose.onNodeWithTag(list).performScrollToNode(hasTestTag(tag)) }.isSuccess }
    }

    /** Saves and says no to the question: the [sheet] is still there with what it had, ready to save again. */
    protected fun declined(save: String, sheet: String) {
        tap(save)
        tap("confirm-no")
        assertTrue(exists(sheet), "'$sheet' closed")
    }

    protected fun closed(sheet: String) = waitFor("'$sheet' to close") { !exists(sheet) }

    /** Answers the question that is open and waits for what the user is told. */
    protected fun confirm(text: Int, error: Boolean = false) {
        val before = notices.size
        tap("confirm-yes")
        told(text, error, before)
    }

    /** BR-XCT-010: a new movement is recorded without a question. */
    protected fun saved(text: Int = com.yourfinanceapp.app.core.Action.TRANSACTION_RECORDED.done) {
        val before = notices.size
        tap("save-transaction")
        told(text, error = false, before)
    }

    protected fun told(text: Int, error: Boolean = true, before: Int = 0) {
        waitFor("a message") { notices.size > before }
        assertEquals(nameOf(text) to error, notices.last().let { nameOf(it.first) to it.second })
        compose.waitForIdle()
    }

    protected fun friend(id: String = "u-luis", first: String = "Luis") = runBlocking {
        db.social().upsertFriend(FriendEntity("f-$id", id, "${first.lowercase()}.x", first, "Gómez", "avatar_fox", null, 0))
    }

    /** One of the user's accounts, already on the server: nothing waits to be uploaded before an online write. */
    protected fun ready(account: String): String = account.also { runBlocking { db.outbox().deleteAll() } }
}
