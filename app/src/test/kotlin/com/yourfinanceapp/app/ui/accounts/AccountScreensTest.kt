package com.yourfinanceapp.app.ui.accounts

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import com.yourfinanceapp.app.cards.domain.CardView
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.CardEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.BalanceChart
import com.yourfinanceapp.rules.account.ChartPoint
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class AccountScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private fun account(id: String, name: String, currency: String, balance: Long, owner: String? = null) =
        AccountEntity(id, name, name.lowercase(), "", "checking", currency, "#1565c0", 0, balance, ownerId = owner)

    private val list = listOf(account("a1", "Wallet", "COP", 100_00), account("a2", "Bank", "COP", 50_00), account("a3", "Shared", "USD", 7_00, owner = "u2"))

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `UI-ACC-004 the list searches, totals by currency and opens an account`() {
        content { AccountsScreen(list, onOpen = { calls += "open $it" }, onNew = { calls += "new" }) }
        compose.onNodeWithText("150 COP").assertExists()
        compose.onAllNodesWithText("7,00 USD").assertCountEquals(2)
        compose.onNodeWithText("Checking · Joint").assertExists()
        compose.onNodeWithTag("accounts-search").performTextInput("wal")
        compose.onNodeWithTag("account-row-a2").assertDoesNotExist()
        tap("account-row-a1")
        tap("accounts-new")
        assertEquals(listOf("open a1", "new"), calls)
    }

    @Test
    fun `AC-ACC-007-03 an account with money in pockets says how much, and one without says nothing`() {
        content { AccountsScreen(list, onOpen = {}, onNew = {}, pocketed = mapOf("a1" to 50_00L)) }
        compose.onAllNodesWithTag("in-pockets", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("In pockets: 50 COP", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `DEC-321 the total says that what is owed is taken off only when something is owed`() {
        val totals = AccountTotals("COP", 3_000_000, emptyList(), listOf("COP" to 150_00L))
        var shown by androidx.compose.runtime.mutableStateOf(list)
        content { AccountsScreen(shown, onOpen = {}, onNew = {}, totals = totals) }
        compose.onNodeWithText("Total of your accounts in COP").assertExists()
        shown = list + list.first().copy(id = "a9", name = "Visa", type = "credit_card", balanceMinor = -100_00, creditLimitMinor = 1_000_00)
        compose.onNodeWithText("Total of your accounts in COP, less what you owe in them").assertExists()
        compose.onNodeWithTag("missing-rates").assertDoesNotExist()
    }

    @Test
    fun `DEC-201 the total in the local currency, and up to three chosen currencies searched among the user's`() {
        val picked = mutableListOf<String>()
        val totals = AccountTotals("COP", 3_000_000, listOf("EUR"), listOf("COP" to 150_00L, "USD" to 7_00L))
        val currencies = listOf("COP", "EUR", "USD").map { com.yourfinanceapp.app.core.db.CurrencyEntity(it, it, "$it name", "$it nombre", true, true, it == "COP") }
        content { AccountsScreen(list, onOpen = {}, onNew = {}, totals = totals, currencies = currencies, onToggleCurrency = { picked += it; true }) }
        compose.onNodeWithTag("accounts-total-local").assertExists()
        compose.onNodeWithTag("missing-rates").assertExists()
        compose.onNodeWithTag("accounts-total-USD").assertExists()
        tap("accounts-choose-currencies")
        compose.onNodeWithTag("pick-currency-search", useUnmergedTree = true).performTextInput("eur")
        compose.onNodeWithTag("pick-currency-USD", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("pick-currency-EUR", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("EUR"), picked)
    }

    @Test
    fun `FR-ACC-007 without accounts the list offers to create the first one`() {
        content { AccountsScreen(emptyList(), onOpen = {}, onNew = { calls += "new" }) }
        tap("accounts-empty-new")
        assertEquals(listOf("new"), calls)
    }

    @Test
    fun `UI-ACC-001 the detail shows the account, its chart and its latest transactions`() {
        val chart = BalanceChart((0..30).map { ChartPoint(LocalDate.of(2026, 11, 1).plusDays(it.toLong()), if (it < 3) null else it * 100L) }, emptyList())
        val row = TransactionRow("t1", "income", "Salary", "cat_salary", "Wallet", null, 1_000_00, "COP", null, 0, "UTC")
        content { AccountDetailScreen(AccountDetail(list[0], chart, listOf(row)), onEdit = { calls += "edit" }, onNewTransaction = { calls += "trx" }, onShowMore = { calls += "more" }) }
        compose.onNodeWithText("Wallet").assertExists()
        compose.onNodeWithTag("account-chart").assertExists()
        compose.onNodeWithTag("trx-t1").assertExists()
        tap("account-edit")
        tap("account-new-transaction")
        tap("account-show-more")
        assertEquals(listOf("edit", "trx", "more"), calls)
    }

    @Test
    fun `FR-ACC-010 a joint account is not edited from its detail`() {
        content { AccountDetailScreen(AccountDetail(list[2], null, emptyList()), onEdit = {}, onNewTransaction = {}, onShowMore = {}) }
        compose.onNodeWithTag("account-edit").assertDoesNotExist()
    }

    @Test
    fun `UI-ACC-002 the form shows credit fields only for the types that have them, and a locked account keeps its type`() {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        content { EditAccountScreen(form, listOf(com.yourfinanceapp.app.core.db.CurrencyEntity("COP", "$", "Colombian peso", "Peso colombiano", true, true, true), com.yourfinanceapp.app.core.db.CurrencyEntity("USD", "US$", "US dollar", "Dólar", true, true, false)), onSave = { calls += "save" }, onDelete = null) }
        compose.onNodeWithTag("acc-limit").assertDoesNotExist()
        tap("acc-type-credit_card")
        compose.onNodeWithTag("acc-limit").assertExists()
        // DEC-275: the rate waits for its type.
        compose.onNodeWithTag("acc-rate").assertDoesNotExist()
        tap("acc-rate-ea")
        compose.onNodeWithTag("acc-rate").assertExists()
        // DEC-172: loans and mortgages are debts with a bank, not new accounts.
        compose.onNodeWithTag("acc-type-loan").assertDoesNotExist()
        compose.onNodeWithTag("acc-type-mortgage").assertDoesNotExist()
        tap("acc-currency")
        tap("currency-USD")
        assertEquals("USD", form.currency)
        form.locked = true
        compose.waitForIdle()
        // BR-ACC-008: with transactions only its own type is shown and the initial balance cannot be typed.
        compose.onNodeWithTag("acc-type-cash").assertDoesNotExist()
        compose.onNodeWithTag("acc-initial").assertIsNotEnabled()
        assertEquals(AccountType.CREDIT_CARD, form.type)
        compose.onNodeWithTag("acc-delete").assertDoesNotExist()
        // The term of a loan that already exists is a whole number of months.
        form.type = AccountType.LOAN
        compose.waitForIdle()
        compose.onNodeWithTag("acc-term").performScrollTo().performTextReplacement("3a6")
        assertEquals("36", form.term)
        form.type = AccountType.CREDIT_CARD
        compose.waitForIdle()
        tap("acc-save")
        assertEquals(listOf("save"), calls)
    }

    @Test
    fun `AC-ACC-002-01 AC-ACC-011-04 AC-XCT-008-01 five types offered, the card rate asks to check it with the bank, and leaving out of statistics is explained`() {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        val cop = com.yourfinanceapp.app.core.db.CurrencyEntity("COP", "$", "Colombian peso", "Peso colombiano", true, true, true)
        content { EditAccountScreen(form, listOf(cop), onSave = {}, onDelete = null) }
        val offered = listOf("general", "cash", "checking", "credit_card", "savings")
        offered.forEach { compose.onNodeWithTag("acc-type-$it").assertExists() }
        // DEC-172, DEC-310: a loan or a mortgage is money borrowed from a bank, and what changes its value by itself is not offered.
        AccountType.entries.map { it.code }.filter { it !in offered }.forEach { compose.onNodeWithTag("acc-type-$it").assertDoesNotExist() }
        tap("acc-type-credit_card")
        tap("acc-rate-ea")
        compose.onNodeWithText("Confirm the rate and its type with your bank", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Its transactions do not count in statistics", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `AC-ACC-002-01 an account that already is an investment can keep its type, also after trying another`() {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        form.fill(account("a1", "Fund", "COP", 10_00).copy(type = "investment"), locked = false)
        content { EditAccountScreen(form, emptyList(), onSave = {}, onDelete = null) }
        tap("acc-type-general")
        compose.onNodeWithTag("acc-type-bonus").assertDoesNotExist()
        tap("acc-type-investment")
        assertEquals(AccountType.INVESTMENT, form.type)
        // With transactions only its own type is there (BR-ACC-008).
        form.fill(account("a1", "Fund", "COP", 10_00).copy(type = "investment"), locked = true)
        compose.waitForIdle()
        compose.onNodeWithTag("acc-type-general").assertDoesNotExist()
        compose.onNodeWithTag("acc-type-investment").assertExists()
    }

    @Test
    fun `BR-ACC-003 amounts are read in the user's format and a wrong one is refused before saving`() {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        form.name = "Visa"; form.type = AccountType.CREDIT_CARD; form.currency = "COP"
        form.initial = "1.250,5"; form.creditLimit = "3000000"; form.rate = "2,5"; form.rateType = RateType.MV
        // DEC-230: a card asks its cash advance rate; without one, its advances use the interest rate.
        assertNull((form.input() as RuleResult.Ok).value.cashAdvanceRate)
        form.advanceRate = "abc"
        assertEquals("cash advance rate must be between 1 and 100 with four decimals", (form.input() as RuleResult.Rejected).violation.detail)
        form.advanceRate = "3,1"
        form.minAlert = false; form.minThreshold = "10"
        val input = (form.input() as RuleResult.Ok).value
        // What is typed is what is owed: it is kept as a negative balance.
        assertEquals(-125_050L, input.initialBalanceMinor)
        assertTrue(com.yourfinanceapp.rules.account.Accounts.checkInitialBalance(input.type, input.initialBalanceMinor, input.creditLimitMinor) is RuleResult.Ok)
        assertEquals(300_000_000L, input.creditLimitMinor)
        assertEquals("2.5", input.interestRate!!.toPlainString())
        assertEquals("3.1", input.cashAdvanceRate!!.toPlainString())
        assertNull(input.minAlertThresholdMinor)
        assertNull(input.termMonths)
        form.initial = "12,345"
        assertEquals("BR-ACC-003", (form.input() as RuleResult.Rejected).violation.ruleId)
        form.initial = "abc"
        assertTrue(form.input() is RuleResult.Rejected)
    }

    @Test
    fun `BR-ACC-008 an account is filled back for editing with its lock`() {
        val form = AccountForm(NumberFormat.COMMA_DOT)
        form.fill(AccountEntity("a9", "Car", "car", "loan", "loan", "COP", "#000000", -500_000, -400_000, interestRate = "1.25", rateType = "ea", termMonths = 24), locked = true)
        assertEquals("5000.00", form.initial)
        assertEquals(-500_000L, (form.apply { name = "Car" }.input() as RuleResult.Ok).value.initialBalanceMinor)
        assertEquals("1.25", form.rate)
        assertEquals(RateType.EA, form.rateType)
        assertEquals("24", form.term)
        assertTrue(form.locked)
        assertFalse(form.hasCreditLimit)
    }

    @Test
    fun `DEC-195 a disabled account shows gray, takes no new transaction and offers to be enabled`() {
        var enabled = 0
        val disabled = list[0].copy(disabled = true)
        assertEquals(com.yourfinanceapp.app.core.db.AccountEntity.DISABLED_GRAY, disabled.shownColor)
        assertEquals(list[0].color, disabled.copy(disabled = false).shownColor)
        content { AccountDetailScreen(AccountDetail(disabled, null, emptyList()), onEdit = {}, onNewTransaction = {}, onShowMore = {}, onEnable = { enabled++ }) }
        compose.onNodeWithTag("account-new-transaction").assertIsNotEnabled()
        compose.onNodeWithTag("account-enable").performClick()
        assertEquals(1, enabled)
    }

    @Test
    fun `DEC-195 the form of a disabled account only edits its name and description`() {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        form.fill(list[0].copy(disabled = true), locked = false)
        content { EditAccountScreen(form, emptyList(), onSave = {}, onDelete = null) }
        compose.onNodeWithTag("acc-name").assertExists()
        compose.onNodeWithTag("acc-description").assertExists()
        compose.onNodeWithTag("acc-initial").assertDoesNotExist()
        compose.onNodeWithTag("acc-excluded").assertDoesNotExist()
    }

    @Test
    fun `DEC-230 the rate of a card is chosen by the words of the statement and says what it is each month`() {
        val form = AccountForm(NumberFormat.DOT_COMMA).apply { type = AccountType.CREDIT_CARD }
        content { EditAccountScreen(form, emptyList(), onSave = {}, onDelete = null) }
        compose.onNodeWithText("These letters are next to the rate on your statement or contract").assertExists()
        listOf("Effective annual · EA", "Monthly · MV", "Nominal annual · NAMV").forEach { compose.onNodeWithText(it).assertExists() }
        // DEC-275: the rate is asked once it is known how the bank gives it.
        listOf("acc-rate", "acc-advance-other").forEach { compose.onNodeWithTag(it).assertDoesNotExist() }
        tap("acc-rate-namv")
        compose.onNodeWithTag("acc-rate").performTextInput("24")
        assertEquals(com.yourfinanceapp.rules.interest.RateType.NAMV, form.rateType)
        compose.onNodeWithText("It is 2 % each month", useUnmergedTree = true).assertExists()
        // 24 % effective each year is 1.8088 % each month.
        tap("acc-rate-ea")
        compose.onNodeWithText("It is 1,8088 % each month", useUnmergedTree = true).assertExists()
        // A monthly rate says what it is each year, as the bank does beside it.
        tap("acc-rate-mv")
        compose.onNodeWithTag("acc-rate").performTextReplacement("2.1594")
        compose.onNodeWithText("It is 29,22 % effective annual", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `DEC-275 another rate for the cash advances is asked only when the card has one`() {
        val form = AccountForm(NumberFormat.DOT_COMMA).apply { type = AccountType.CREDIT_CARD; currency = "COP"; rateType = RateType.EA; rate = "24" }
        content { EditAccountScreen(form, emptyList(), onSave = {}, onDelete = null) }
        compose.onNodeWithTag("acc-advance-rate").assertDoesNotExist()
        tap("acc-advance-other")
        compose.onNodeWithTag("acc-advance-rate").performTextInput("29.2230")
        assertEquals(0, java.math.BigDecimal("29.223").compareTo((form.input() as RuleResult.Ok).value.cashAdvanceRate))
        tap("acc-advance-other")
        assertNull((form.input() as RuleResult.Ok).value.cashAdvanceRate)
        // A card that already has one opens with it.
        val stored = AccountForm(NumberFormat.DOT_COMMA).apply { fill(AccountEntity("c", "Visa", "visa", "", "credit_card", "COP", "#000000", 0, 0, creditLimitMinor = 1, interestRate = "24.0000", rateType = "ea", cashAdvanceRate = "36.5000", cutoffDay = 15, paymentDay = 5), locked = false) }
        assertEquals(listOf<Any?>("24", "36,5", true, 15, 5), listOf(stored.rate, stored.advanceRate, stored.otherAdvanceRate, stored.cutoffDay, stored.paymentDay))
    }

    @Test
    fun `BR-ACC-034 the calendar opens on the next month that has the day`() {
        val today = java.time.LocalDate.of(2026, 2, 10)
        assertEquals(listOf("2026-02-28", "2026-03-31", "2026-02-01"), listOf(28, 31, 1).map { dateWithDay(it, today).toString() })
    }

    @Test
    fun `AC-ACC-022-02 only a savings, checking or general account has a debit card in its form, and it needs a name`() {
        val form = AccountForm(NumberFormat.DOT_COMMA).apply { name = "Bank"; currency = "COP" }
        content { EditAccountScreen(form, emptyList(), onSave = {}, onDelete = null, onDebitCard = { calls += "card" }) }
        tap("acc-type-debit_card")
        assertEquals(listOf("card"), calls)
        for (type in AccountType.entries.filter { it.offered }) {
            tap("acc-type-${type.code}")
            compose.onNodeWithTag("acc-debit").run { if (type.acceptsDebitCard) assertExists() else assertDoesNotExist() }
        }
        tap("acc-type-savings")
        assertNull((form.cards("Fee") as RuleResult.Ok).value.debit)
        tap("acc-debit")
        compose.onNodeWithTag("acc-debit-name").performTextInput("Visa debit")
        assertEquals("Visa debit", (form.cards("Fee") as RuleResult.Ok).value.debit)
        // Turned to another type, the card is not sent.
        tap("acc-type-cash")
        assertNull((form.cards("Fee") as RuleResult.Ok).value.debit)
    }

    @Test
    fun `AC-ACC-002-03 each type of account says what it is for`() {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        content { EditAccountScreen(form, emptyList(), onSave = {}, onDelete = null) }
        val said = mutableSetOf<String>()
        for (type in AccountType.entries.filter { it.offered }) {
            tap("acc-type-${type.code}")
            said += compose.onNodeWithTag("acc-type-meaning").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        }
        assertEquals(5, said.size)
        assertTrue(said.any { it.startsWith("The bank lends you up to a limit") })
        // The accounts that already have another type say it too.
        assertEquals(AccountType.entries.size, AccountType.entries.map { com.yourfinanceapp.app.ui.common.Labels.accountTypeMeaning(it) }.toSet().size)
        val kept = listOf(AccountType.LOAN, AccountType.MORTGAGE).map { com.yourfinanceapp.app.ui.common.Labels.accountTypeMeaning(it) }
        assertEquals(listOf(com.yourfinanceapp.app.R.string.acc_about_loan, com.yourfinanceapp.app.R.string.acc_about_mortgage), kept)
    }

    @Test
    fun `AC-ACC-022-05 the cards are apart from the accounts, and are found by their name and that of their account`() {
        val bank = account("a7", "Bank", "COP", 10_00).copy(type = "savings")
        val credit = account("a8", "Gold", "COP", -5_00).copy(type = "credit_card")
        val visa = CardView(CardEntity("k1", "debit", "Visa debit", "a7"), "Visa debit", bank, bank)
        content { AccountsScreen(list + bank + credit, onOpen = { calls += it }, onNew = {}, cards = listOf(visa), onCard = { calls += it }, onNewDebit = { calls += "debit" }, onNewCredit = { calls += "credit" }) }
        fun reach(tag: String) = compose.onNodeWithTag("accounts-list").performScrollToNode(hasTestTag(tag))
        reach("card-row-k1"); compose.onNodeWithText("Debit card · Bank").assertExists(); tap("card-row-k1")
        reach("account-row-a8"); tap("account-row-a8")
        reach("cards-new-debit"); tap("cards-new-debit"); tap("cards-new-credit")
        assertEquals(listOf("k1", "a8", "debit", "credit"), calls)
        reach("accounts-search")
        compose.onNodeWithTag("accounts-search").performTextInput("visa")
        compose.onNodeWithTag("card-row-k1").assertExists()
        compose.onNodeWithTag("account-row-a7").assertDoesNotExist()
        compose.onNodeWithTag("cards-new-debit").assertDoesNotExist()
    }

    @Test
    fun `AC-ACC-029-01 the balance is adjusted by the movement that is missing`() {
        val asked = mutableListOf<com.yourfinanceapp.rules.account.BalanceAdjustment>()
        content { AdjustBalanceSheet(com.yourfinanceapp.rules.ledger.AccountType.SAVINGS, 500_000_00, "COP", onAdjust = { asked += it }, onDismiss = {}) }
        compose.onNodeWithText("In the app: 500.000 COP").assertExists()
        fun type(text: String) {
            tap("adjust-amount")
            text.forEach { compose.onNodeWithTag("calc-$it", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick) }
            compose.onNodeWithTag("amount-save", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        type("500000")
        compose.onNodeWithTag("amount-error").assertExists()
        tap("adjust-amount")
        compose.onNodeWithTag("calc-⌫", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("amount-save", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("An expense of 450.000 COP is missing").assertExists()
        tap("adjust-continue")
        assertEquals(listOf(com.yourfinanceapp.rules.account.BalanceAdjustment(com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, 450_000_00)), asked)
    }

    @Test
    fun `AC-ACC-029-03 a loan that owes less is told to record its payment, and nothing is proposed`() {
        val asked = mutableListOf<com.yourfinanceapp.rules.account.BalanceAdjustment>()
        content { AdjustBalanceSheet(com.yourfinanceapp.rules.ledger.AccountType.LOAN, -10_000_00, "COP", onAdjust = { asked += it }, onDismiss = {}) }
        tap("adjust-amount")
        "9000".forEach { compose.onNodeWithTag("calc-$it", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick) }
        compose.onNodeWithTag("amount-save", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("If you owe less, record the installment or a payment ahead").assertExists()
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `FR-ACC-029 the detail of an account offers to adjust its balance unless it is disabled`() {
        content { AccountDetailScreen(AccountDetail(list[0], null, emptyList()), onEdit = {}, onNewTransaction = {}, onShowMore = {}, onAdjust = {}) }
        tap("account-adjust")
        compose.onNodeWithTag("adjust-sheet", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `DEC-259 a new account asks for its type before anything else`() {
        val form = AccountForm(NumberFormat.DOT_COMMA).apply { name = "Bank"; currency = "COP" }
        assertEquals("choose_type", (form.input() as com.yourfinanceapp.rules.RuleResult.Rejected).violation.detail)
        form.type = com.yourfinanceapp.rules.ledger.AccountType.CASH
        assertEquals(com.yourfinanceapp.rules.ledger.AccountType.CASH, (form.input() as com.yourfinanceapp.rules.RuleResult.Ok).value.type)
    }
}
