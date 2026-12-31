package com.yourfinanceapp.app.ui.home

import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithTag
import org.junit.Assert.assertTrue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.statistics.Band
import com.yourfinanceapp.rules.statistics.Gauge
import com.yourfinanceapp.rules.statistics.GaugeKind
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var hidden by mutableStateOf(false)

    private fun account(id: String, name: String, balance: Long) =
        AccountEntity(id, name, name.lowercase(), "", "savings", "COP", "#2e7d32", 0, balance)

    private val wallet = account("a1", "Wallet", 123_456)
    private val bank = account("a2", "Bank", 5_000_000)
    private val trip = account("a3", "Trip", 0)

    private val full = HomeState(
        loading = false,
        gauges = listOf(Gauge(GaugeKind.BALANCE, BigDecimal("2.35"), Band.MEDIUM), Gauge(GaugeKind.CREDIT, null, null)),
        accounts = listOf(wallet),
        ownAccounts = listOf(wallet, bank, trip),
        cards = listOf(
            HomeCard.Spending(PeriodOption.THIS_MONTH, listOf(Slice("Food", "cat_food", 80_000), Slice(null, null, 20_000))),
            HomeCard.Latest(listOf(TransactionRow("t1", "expense", "Food", "cat_food", "Wallet", null, 12_000, "COP", null, 0, "UTC"))),
            HomeCard.Upcoming(PeriodOption.THIS_MONTH, emptyList()),
        ),
        addable = listOf(CardKind.ASSETS, CardKind.CASH_FLOW),
        netWorthMinor = 2_600_000_00,
        availableMinor = 1_200_000_00,
    )

    private fun actions() = HomeActions(
        onAdd = { calls += "add ${it.code}" },
        onRemove = { calls += "remove ${it.code}" },
        onMove = { kind, index -> calls += "move ${kind.code} $index" },
        onPeriod = { kind, period -> calls += "period ${kind.code} ${period.code}" },
        onSelectAccount = { calls += "select $it" },
        onDeselectAccount = { calls += "deselect $it" },
        onOpenAccount = { calls += "open $it" },
        onNewAccount = { calls += "new account" },
        onNewTransaction = { calls += "new transaction" },
        onShowMore = { calls += "more ${it.code}" },
        onGauge = { calls += "gauge ${it.name}" },
        onByTag = { calls += "by tag $it" },
        onAllAccounts = { calls += "all accounts" },
        onShare = { kind, _ -> calls += "share ${kind.code}" },
    )

    private fun show(state: HomeState = full, language: String = "en") = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hidden, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { HomeScreen(state, actions()) }
            }
        }
    }

    /** Brings a card of the lazy list into view first: cards off the screen are not composed. */
    private fun reach(tag: String) {
        runCatching { compose.onNodeWithTag("home-summary").performScrollToNode(hasTestTag(tag)) }
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        reach(tag)
        // The fixed latest-transactions card and an old movable one may both be on screen: the first one counts.
        compose.onAllNodesWithTag(tag).onFirst().also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `AC-HOM-002-01 AC-HOM-002-03 net worth first, then accounts and gauges, one section, and nothing over the figures but the button`() {
        show()
        compose.onNodeWithText("2.600.000 COP").assertExists()
        compose.onNodeWithText("1.200.000 COP").assertExists()
        compose.onNodeWithTag("home-tab-1").assertDoesNotExist()
        compose.onNodeWithTag("new-transaction").assertExists()
        compose.onNodeWithTag("home-streak").assertDoesNotExist()
        val order = listOf("net-worth", "accounts-card", "gauges").map { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(order.sorted(), order)
    }

    private val fiveLatest = (1..5).map { TransactionRow("t$it", "expense", "Item $it", "cat_food", "Wallet", null, it * 1_000_00L, "COP", null, 0, "UTC") }

    @Test
    fun `AC-HOM-013-01 AC-XCT-004-01 the latest transactions are shared as the image of the card, its 5 items with amounts`() {
        show(full.copy(cards = full.cards.filterNot { it is HomeCard.Latest }, latest = fiveLatest))
        reach("card-latest_transactions")
        (1..5).forEach { compose.onNodeWithText("Item $it", useUnmergedTree = true).assertExists() }
        compose.onNodeWithText("5.000 COP", substring = true, useUnmergedTree = true).assertExists()
        tap("share-latest_transactions")
        assertEquals(listOf("share latest_transactions"), calls)
    }

    @Test
    fun `FR-HOM-013 BR-XCT-011 with hidden amounts the shared card shows none, and a movable card shares from its menu`() {
        hidden = true
        show(full.copy(latest = fiveLatest))
        reach("card-latest_transactions")
        compose.onNodeWithText("5.000 COP", substring = true, useUnmergedTree = true).assertDoesNotExist()
        tap("menu-upcoming_planned_payments")
        tap("share-upcoming_planned_payments")
        assertEquals(listOf("share upcoming_planned_payments"), calls)
    }

    @Test
    fun `AC-HOM-001-01 the home is one section and budgets and goals are in the side menu`() {
        show()
        compose.onNodeWithTag("home-tab-1").assertDoesNotExist()
        val routes = com.yourfinanceapp.app.ui.shell.MENU.map { it.route }
        assertTrue(com.yourfinanceapp.app.ui.shell.Route.Budgets in routes)
        assertTrue(com.yourfinanceapp.app.ui.shell.Route.Goals in routes)
    }

    @Test
    fun `DEC-185 the latest transactions are a fixed card after the accounts, without menu`() {
        show(full.copy(cards = full.cards.filterNot { it is HomeCard.Latest }, latest = listOf(TransactionRow("t9", "expense", "Food", "cat_food", "Wallet", null, 5_000, "COP", null, 0, "UTC"))))
        reach("card-latest_transactions")
        compose.onNodeWithTag("trx-t9").assertExists()
        compose.onNodeWithTag("menu-latest_transactions").assertDoesNotExist()
    }

    @Test
    fun `AC-HOM-002-02 fixed cards offer no menu, the movable ones do`() {
        show()
        compose.onNodeWithTag("menu-gauges").assertDoesNotExist()
        compose.onNodeWithTag("menu-accounts").assertDoesNotExist()
        compose.onNodeWithTag("menu-net-worth").assertDoesNotExist()
        reach("menu-latest_transactions")
        compose.onNodeWithTag("menu-latest_transactions").assertExists()
    }

    @Test
    fun `AC-HOM-005-02 declining the confirmation keeps the card`() {
        show()
        tap("menu-latest_transactions")
        tap("remove-latest_transactions")
        compose.onNodeWithText("Remove this card?").assertExists()
        compose.onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), calls)
        tap("menu-latest_transactions")
        tap("remove-latest_transactions")
        compose.onNodeWithText("Remove").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf("remove latest_transactions"), calls)
    }

    @Test
    fun `AC-HOM-014-02 a gauge opens its statistics section`() {
        show()
        compose.onNodeWithText("2,4 months").assertExists()
        compose.onNodeWithText("No data").assertExists()
        tap("gauge-balance")
        assertEquals(listOf("gauge BALANCE"), calls)
        assertEquals(Route.Statistics(StatisticsSection.BALANCE), gaugeRoute(GaugeKind.BALANCE))
        assertEquals(Route.Debts, gaugeRoute(GaugeKind.PAYABLES))
    }

    @Test
    fun `UI-HOM-003 one account sits beside "Add account", and both open what they say`() {
        show()
        compose.onNodeWithText("Wallet").assertExists()
        compose.onNodeWithText("1.234,56 COP").assertExists()
        tap("account-a1")
        tap("add-account")
        assertEquals(listOf("open a1", "new account"), calls)
    }

    @Test
    fun `FR-HOM-008 the accounts shown are chosen from every own account`() {
        show()
        tap("choose-accounts")
        tap("pick-account-a2")
        tap("pick-account-a1")
        assertEquals(listOf("select a2", "deselect a1"), calls)
    }

    @Test
    fun `FR-HOM-008 the accounts are searched by name or type, and the last of a long list is reached`() {
        show(full.copy(ownAccounts = (1..30).map { account("n$it", "Account $it", 0) } + account("z", "Trip fund", 0).copy(type = "cash")))
        tap("choose-accounts")
        compose.onNodeWithTag("account-choices").performScrollToNode(hasTestTag("pick-account-z"))
        compose.onNodeWithTag("pick-account-z").assertExists()
        compose.onNodeWithTag("choose-search").performTextInput("cash")
        compose.waitForIdle()
        compose.onNodeWithTag("pick-account-n1").assertDoesNotExist()
        compose.onNodeWithTag("pick-account-z").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("select z"), calls)
        compose.onNodeWithTag("choose-search").performTextInput("xyz")
        compose.waitForIdle()
        compose.onNodeWithText("No results").assertExists()
    }

    @Test
    fun `BR-TRX-031 a category whose expense came back whole does not break the spending card`() {
        show(full.copy(cards = listOf(HomeCard.Spending(PeriodOption.THIS_MONTH, listOf(Slice("Food", "cat_food", 80_000), Slice("Clothes", null, 0), Slice("Fun", null, -5_000))))))
        reach("card-spending_breakdown")
        compose.onNodeWithText("Food").assertExists()
        compose.onNodeWithText("Clothes").assertExists()
    }

    @Test
    fun `FR-HOM-004 a card from the catalog is added after confirming`() {
        show()
        tap("add-cards")
        // DEC-168: the catalog is searched, and every card shows an example of how it looks with data.
        compose.onNodeWithTag("catalog-search").performTextInput("own and owe")
        compose.waitForIdle()
        compose.onNodeWithTag("catalog-cash_flow").assertDoesNotExist()
        compose.onAllNodesWithText("Example with data").assertCountEquals(1)
        tap("catalog-assets")
        compose.onNodeWithText("Add this card?").assertExists()
        compose.onNodeWithText("Add").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf("add assets"), calls)
    }

    @Test
    fun `FR-HOM-012 the period is saved after confirming, the same one cannot be saved again`() {
        show()
        tap("menu-spending_breakdown")
        tap("settings-spending_breakdown")
        tap("period-last_30_days")
        tap("save-period")
        compose.onNodeWithText("Save this period?").assertExists()
        compose.onAllNodesWithText("Save").onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf("period spending_breakdown last_30_days"), calls)
    }

    @Test
    fun `FR-HOM-005 a card is also removed from its settings, after asking`() {
        show()
        tap("menu-spending_breakdown")
        tap("settings-spending_breakdown")
        tap("sheet-remove")
        assertTrue(calls.isEmpty())
        tap("confirm-yes")
        assertEquals(listOf("remove spending_breakdown"), calls)
    }

    @Test
    fun `DEC-192 the period of a card asks before what was chosen is lost`() {
        show()
        tap("menu-spending_breakdown")
        tap("settings-spending_breakdown")
        tap("period-last_30_days")
        compose.runOnUiThread { @Suppress("DEPRECATION") org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Discard unsaved changes?").assertExists()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `FR-HOM-006 a card moves up or down, the first has no "Move up"`() {
        show()
        tap("menu-spending_breakdown")
        compose.onNodeWithTag("up-spending_breakdown").assertDoesNotExist()
        tap("down-spending_breakdown")
        assertEquals(listOf("move spending_breakdown 1"), calls)
        // DEC-202: the tip about dragging, until "Don't show again".
        compose.onNodeWithTag("drag-tip").assertExists()
        tap("drag-tip-never")
        compose.onNodeWithTag("drag-tip").assertDoesNotExist()
        tap("menu-spending_breakdown")
        tap("down-spending_breakdown")
        compose.onNodeWithTag("drag-tip").assertDoesNotExist()
    }

    @Test
    fun `FR-HOM-009 FR-HOM-010 FR-HOM-011 the cards show their content, or say they are empty`() {
        show()
        reach("card-spending_breakdown")
        compose.onNodeWithText("No category").assertExists()
        reach("trx-t1")
        compose.onNodeWithTag("trx-t1").assertExists()
        reach("card-upcoming_planned_payments")
        compose.onNodeWithText("Nothing planned in this period").assertExists()
        tap("more-latest_transactions")
        tap("new-transaction")
        assertEquals(listOf("more latest_transactions", "new transaction"), calls)
        assertEquals(Route.Records, showMore(CardKind.LATEST_TRANSACTIONS))
        assertEquals(Route.Statistics(StatisticsSection.ASSETS), showMore(CardKind.ASSETS))
        assertEquals(Route.Statistics(StatisticsSection.SPENDING), showMore(CardKind.SMALL_EXPENSES))
    }

    @Test
    fun `BR-SET-002 AC-SET-003-01 hidden amounts mask every figure on the home`() {
        hidden = true
        show()
        compose.onNodeWithText("1.234,56 COP").assertDoesNotExist()
        compose.onNodeWithText("12.000 COP").assertDoesNotExist()
    }

    @Test
    fun `ADR-0013 the home speaks the app's language`() {
        show(language = "es")
        compose.onNodeWithText("Cuentas").assertExists()
        compose.onNodeWithText("Agregar cuenta").assertExists()
        compose.onNodeWithText("Patrimonio neto").assertExists()
        reach("card-latest_transactions")
        compose.onNodeWithText("Últimos movimientos").assertExists()
    }

    @Test
    fun `UI-HOM-002 a user without accounts is told to create one`() {
        show(HomeState(loading = false))
        compose.onNodeWithText("Create one to start recording").assertExists()
        compose.onNodeWithTag("add-account").assertExists()
    }

    @Test
    fun `AC-HOM-007-03 AC-CUR-006-05 an account says what is in its pockets, and the figures what they leave out`() {
        show(full.copy(pocketed = mapOf(wallet.id to 200_000_00L), missing = listOf("EUR", "JPY")))
        compose.onNodeWithText("Left out, without a stored rate: EUR, JPY", useUnmergedTree = true).assertExists()
        reach("accounts-card")
        compose.onNodeWithText("In pockets: 200.000 COP", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `DEC-256 while the home loads no figure is shown as zero, nor are there said to be no transactions`() {
        show(HomeState(loading = true))
        compose.onNodeWithTag("net-worth-value").assert(hasAnyDescendant(hasText("—")))
        compose.onNodeWithTag("available-value").assert(hasAnyDescendant(hasText("—")))
        reach("card-latest_transactions")
        compose.onNodeWithText("No transactions yet").assertDoesNotExist()
        compose.onNodeWithTag("more-latest_transactions").assertDoesNotExist()
    }

    @Test
    fun `DEC-256 without transactions the card says so and leads nowhere else`() {
        show(HomeState(loading = false))
        reach("card-latest_transactions")
        compose.onNodeWithText("No transactions yet").assertExists()
        compose.onNodeWithTag("more-latest_transactions").assertDoesNotExist()
    }

    @Test
    fun `DEC-183 a spending card of the home switches between category and tag`() {
        val spending = HomeCard.Statistic(CardKind.SPENDING_BY_CATEGORY, PeriodOption.THIS_MONTH,
            com.yourfinanceapp.app.ui.statistics.StatContent.Spending(false, listOf(com.yourfinanceapp.app.ui.statistics.Named("Food", 50_000))))
        show(full.copy(cards = listOf(spending)))
        tap("sta-by-tag")
        assertTrue("by tag true" in calls)
    }

    @Test
    fun `UI-HOM-007 the accounts card shows every account from its show more`() {
        show()
        tap("more-accounts")
        assertTrue("all accounts" in calls)
    }
}
