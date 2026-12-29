package com.yourfinanceapp.app.ui.debts

import com.yourfinanceapp.app.support.PlayedPeople
import org.junit.Assert.assertNull
import com.yourfinanceapp.app.ui.currencies.LocalRates
import com.yourfinanceapp.app.support.PlayedRates
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.DebtDueDateChangeEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtRecordEntity
import com.yourfinanceapp.app.debts.domain.DebtListEntry
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.NamedOption
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class DebtScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 10)
    private val options = TransactionOptions(
        accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 10_000_000), AccountOption("a2", "Dollars", AccountType.SAVINGS, "USD", "#1565c0", 0),
            AccountOption("loan", "Car loan", AccountType.LOAN, "COP", "#000000", 0)),
        people = listOf(NamedOption("p1", "Ana Gómez")),
    )
    private val rates = PlayedRates("COP" to "4000")
    private val people = PlayedPeople()

    private fun debt(id: String, kind: DebtKind, due: String?, status: String = "active") =
        DebtEntity(id, kind.code, "p1", "a1", "COP", 100_000_00, 40_000_00, due, status, "t-$id", 0)
    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language), LocalRates provides rates) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** FR-XCT-001: an amount is typed on the calculator keys and saved. */
    private fun typeAmount(tag: String, keys: String) {
        tap(tag)
        tap("calc-C")
        keys.forEach { tap("calc-$it") }
        tap("amount-save")
    }

    @Test
    fun `UI-DBT-001 active debts show who owes, the outstanding amount, an overdue due date and add a record`() {
        val active = listOf(DebtListEntry(debt("d1", DebtKind.LENT, "2026-12-01"), "Ana Gómez"))
        var filters = DebtFilters()
        content { DebtsScreen(active, emptyList(), filters, today, DebtsActions(onFilters = { filters = it }, onOpen = { calls += "open $it" }, onRecord = { calls += "record ${it.id}" })) }
        compose.onNodeWithText("Owes you").assertExists()
        compose.onNodeWithText("40.000 COP").assertExists()
        tap("debt-record-d1")
        tap("debt-d1")
        tap("debts-kind-borrowed")
        assertEquals(DebtKind.BORROWED, filters.kind)
        assertEquals(listOf("record d1", "open d1"), calls)
    }

    @Test
    fun `BR-DBT-008 with 10 active debts "View all" shows every one`() {
        val active = (1..10).map { DebtListEntry(debt("d$it", DebtKind.BORROWED, "2027-01-0${it % 9 + 1}"), "P$it") }
        var filters = DebtFilters()
        content { DebtsScreen(active, emptyList(), filters, today, DebtsActions(onFilters = { filters = it })) }
        compose.onNodeWithTag("debts-list-0").performScrollToNode(hasTestTag("debts-view-all"))
        tap("debts-view-all")
        assertTrue(filters.showAll)
    }

    @Test
    fun `UI-DBT-001 the floating button offers I lent and I borrowed`() {
        content { DebtsScreen(emptyList(), emptyList(), DebtFilters(), today, DebtsActions(onLent = { calls += "lent" }, onBorrowed = { calls += "borrowed" })) }
        tap("debts-new")
        tap("debts-lent")
        tap("debts-new")
        tap("debts-borrowed")
        assertEquals(listOf("lent", "borrowed"), calls)
    }

    @Test
    fun `FR-DBT-004 a record is a repayment or an increase with account and amount`() {
        val saved = mutableListOf<DebtRecordInput>()
        content { DebtRecordSheet(RecordDraft(debt("d1", DebtKind.LENT, "2027-01-01")), options, onSave = { saved += it }, onDismiss = {}) }
        tap("record-increase")
        tap("record-repay")
        compose.onNodeWithTag("record-repay").assertIsSelected()
        tap("record-increase")
        typeAmount("record-amount", "1500,5")
        tap("record-save")
        assertEquals(DebtAction.INCREASE, saved.single().action)
        assertEquals(150_050L, saved.single().amountMinor)
        assertEquals("a1", saved.single().accountId)
        assertNull(saved.single().accountAmountMinor)
        compose.onNodeWithTag("record-converted").assertDoesNotExist()
    }

    @Test
    fun `BR-DBT-003 a record in an account of another currency moves there what the rate of the day says`() {
        val saved = mutableListOf<DebtRecordInput>()
        content { DebtRecordSheet(RecordDraft(debt("d1", DebtKind.LENT, "2027-01-01")), options, onSave = { saved += it }, onDismiss = {}) }
        tap("record-account")
        tap("record-accounts-a2")
        typeAmount("record-amount", "40000")
        compose.onNodeWithTag("record-converted-amount", useUnmergedTree = true).assertTextEquals("In the account: 10,00 USD")
        compose.onNodeWithTag("record-converted-rate", useUnmergedTree = true).assertTextContains("1 USD = 4.000 COP", substring = true)
        tap("record-save")
        assertEquals(4_000_000L, saved.single().amountMinor)
        assertEquals(1_000L, saved.single().accountAmountMinor)
    }

    @Test
    fun `BR-DBT-006 lending from an account of another currency is checked with what it holds there`() {
        val saved = mutableListOf<DebtRecordInput>()
        content { DebtRecordSheet(RecordDraft(debt("d1", DebtKind.LENT, "2027-01-01")), options, onSave = { saved += it }, onDismiss = {}) }
        tap("record-increase")
        tap("record-account")
        tap("record-accounts-a2")
        // "Dollars" is empty: not even 1.00 USD, the 4,000 COP of the record, leaves it.
        typeAmount("record-amount", "4000")
        compose.onNodeWithText("More than the account holds: 0,00 USD", substring = true).assertExists()
    }

    @Test
    fun `FR-DBT-007 the detail shows records and the due date history, and extends an active debt`() {
        val d = debt("d1", DebtKind.BORROWED, "2027-02-01")
        val detail = DebtDetail(d, "Ana Gómez", "Wallet", listOf(DebtRecordEntity("r1", "d1", "repay", "a1", 60_000_00, null, "t9", 0)),
            listOf(DebtDueDateChangeEntity("c1", "d1", "2027-01-01", "2027-02-01")))
        content { DebtDetailScreen(detail, onExtend = { calls += "extend" }) }
        compose.onNodeWithText("You owe").assertExists()
        compose.onNodeWithTag("record-r1").assertExists()
        compose.onNodeWithTag("debt-due-changes").assertExists()
        tap("debt-extend")
        assertEquals(listOf("extend"), calls)
    }

    @Test
    fun `FR-DBT-007 the records go newest first, 5 at a time, can be turned around and open their movement`() {
        val records = (1..7).map { DebtRecordEntity("r$it", "d1", "repay", "a1", it * 100L, null, "t$it", it * 1_000L) }
        val opened = mutableListOf<String>()
        content {
            androidx.compose.runtime.CompositionLocalProvider(com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction provides { id: String -> opened += id }) {
                DebtDetailScreen(DebtDetail(debt("d1", DebtKind.BORROWED, "2027-02-01"), "Ana", null, records, emptyList()), onExtend = {})
            }
        }
        compose.onNodeWithTag("record-r7").assertExists()
        compose.onNodeWithTag("record-r2").assertDoesNotExist()
        tap("records-more")
        compose.onNodeWithTag("record-r1").assertExists()
        tap("record-r7")
        assertEquals(listOf("t7"), opened)
        // And the movement the debt began with.
        tap("debt-open-movement")
        assertEquals(listOf("t7", "t-d1"), opened)
        tap("records-order")
        compose.onNodeWithText("Oldest first").assertExists()
    }

    @Test
    fun `FR-DBT-007 the changes of the due date go newest first, 5 at a time, and can be turned around`() {
        // Kept in any order: each change moves the date later, so their dates give it.
        val changes = (1..7).map { DebtDueDateChangeEntity("c$it", "d1", "2027-0$it-01", "2027-0${it + 1}-01") }.shuffled(java.util.Random(7))
        content { DebtDetailScreen(DebtDetail(debt("d1", DebtKind.BORROWED, "2027-08-01"), "Ana", null, emptyList(), changes), onExtend = {}) }
        fun top(id: String) = compose.onNodeWithTag("due-change-$id", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("c7") < top("c6"))
        compose.onNodeWithTag("due-change-c2", useUnmergedTree = true).assertDoesNotExist()
        tap("due-changes-more")
        compose.onNodeWithTag("due-change-c1", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("due-changes-more").assertDoesNotExist()
        tap("due-changes-order")
        assertTrue(top("c1") < top("c2"))
    }

    @Test
    fun `FR-DBT-009 a closed debt is not extended`() {
        content { DebtDetailScreen(DebtDetail(debt("d1", DebtKind.LENT, "2027-02-01", "closed"), "Ana", null, emptyList(), emptyList()), onExtend = {}) }
        compose.onNodeWithTag("debt-extend").assertDoesNotExist()
    }

    @Test
    fun `FR-DBT-001 a loan takes person, account, amount, currency and due date`() {
        val form = DebtForm(DebtKind.LENT)
        fun exchange() = rates.exchange(form.currency(options) ?: "COP", form.accountId?.let { id -> options.accounts.first { it.id == id }.currency } ?: "COP").takeIf { it.from != it.to }
        content { NewDebtScreen(form, options, onSave = { calls += "save" }, people = people, exchange = exchange()) }
        tap("debt-person")
        tap("debt-people-p1")
        tap("debt-account")
        tap("debt-accounts-a1")
        typeAmount("debt-amount", "200000")
        compose.onNodeWithTag("debt-converted").assertDoesNotExist()
        // The currency beside the amount is any of the user's (BR-DBT-003); the account's own is no choice.
        form.typeIn("COP", options)
        assertNull(form.currency)
        form.typeIn("USD", options)
        compose.waitForIdle()
        compose.onNodeWithTag("debt-converted-amount", useUnmergedTree = true).assertTextEquals("In the account: 800.000.000 COP")
        assertEquals("BR-TRX-027", (form.input(NumberFormat.DOT_COMMA, options) as RuleResult.Rejected).violation.ruleId)
        val input = (form.input(NumberFormat.DOT_COMMA, options, exchange()) as RuleResult.Ok).value
        assertEquals("p1", input.counterpartyId)
        assertEquals("USD", input.currency)
        assertEquals(200_000_00L, input.amountMinor)
        assertEquals(800_000_000_00L, input.accountAmountMinor)
        tap("debt-save")
        assertEquals(listOf("save"), calls)
        // The due date is optional and can be taken away.
        compose.onNodeWithTag("debt-due-none").assertDoesNotExist()
        tap("debt-due"); tap("day-save")
        assertTrue(form.dueDate != null)
        tap("debt-due-none")
        assertNull(form.dueDate)
    }

    @Test
    fun `AC-DBT-017-01 the interest is worked out while typing, with the next six months`() {
        val form = DebtForm(DebtKind.BORROWED).apply { personId = "p1"; accountId = "a1"; amount = "1000000" }
        content { NewDebtScreen(form, options, onSave = {}, people = people) }
        compose.onNodeWithTag("debt-rate").assertDoesNotExist()
        tap("debt-has-interest")
        assertEquals("rate", (form.input(NumberFormat.DOT_COMMA, options) as RuleResult.Rejected).violation.detail)
        form.rate = "2,5"
        compose.waitForIdle()
        compose.onNodeWithTag("debt-interest-month", useUnmergedTree = true).assertTextEquals("25.000 COP of interest each month (2,5 %)")
        tap("debt-interest-more")
        compose.onNodeWithTag("debt-interest-after", useUnmergedTree = true).assertTextEquals("In 6 months: 150.000 COP of interest, and 1.000.000 COP still owed")
        val input = (form.input(NumberFormat.DOT_COMMA, options) as RuleResult.Ok).value
        assertEquals(listOf(null, java.math.BigDecimal("2.5")), listOf(input.dueDate, input.monthlyRate))
    }

    @Test
    fun `FR-DBT-018 a debt without a due date is forgiven, its interest recorded, and what was forgiven owed again`() {
        val state = androidx.compose.runtime.mutableStateOf(debt("d1", DebtKind.LENT, null).copy(monthlyRate = "2"))
        content { DebtDetailScreen(DebtDetail(state.value, "Ana", null, emptyList(), emptyList()), onExtend = { calls += "date" }, onForgive = { calls += "forgive $it" }, onInterest = { calls += "interest $it" }, today = today) }
        compose.onNodeWithTag("debt-due-date", useUnmergedTree = true).assertTextEquals("No due date")
        tap("debt-extend"); tap("debt-interest-record"); tap("debt-forgive")
        state.value = state.value.copy(outstandingMinor = 0, status = "closed", forgivenMinor = 40_000_00)
        compose.waitForIdle()
        compose.onNodeWithTag("debt-forgiven", useUnmergedTree = true).assertTextEquals("You forgave 40.000 COP")
        compose.onNodeWithTag("debt-interest").assertDoesNotExist()
        tap("debt-unforgive")
        assertEquals(listOf("date", "interest 80000", "forgive false", "forgive true"), calls)
    }

    @Test
    fun `DEC-172 borrowing is from a person, a bank, or a credit card that the user has`() {
        content { BorrowChoiceScreen(options.copy(loaded = true), onPerson = { calls += "person" }, onBank = { calls += "bank" }, onCard = { calls += "card $it" }, onNewCard = { calls += "new" }) }
        tap("borrow-person")
        tap("borrow-bank")
        tap("borrow-card")
        // DEC-173: only credit cards are offered for a cash advance.
        compose.onNodeWithTag("borrow-cards-a1").assertDoesNotExist()
        compose.onNodeWithTag("borrow-cards-loan").assertDoesNotExist()
        // Without cards it says so, in place of an empty search, and offers to create one (DEC-230).
        compose.onNodeWithTag("borrow-cards-empty").assertExists()
        compose.onNodeWithTag("borrow-cards-search").assertDoesNotExist()
        tap("borrow-new-card")
        assertEquals(listOf("person", "bank", "new"), calls)
    }

    @Test
    fun `DEC-230 a card asked for before the accounts were read waits for them, it does not say there are none`() {
        val card = AccountOption("v", "Visa", AccountType.CREDIT_CARD, "COP", "#000000", 0, creditLimitMinor = 2_000_000_00)
        val read = androidx.compose.runtime.mutableStateOf(TransactionOptions())
        content { BorrowChoiceScreen(read.value, onPerson = {}, onBank = {}, onCard = { calls += "card $it" }, onNewCard = {}) }
        tap("borrow-card")
        compose.onNodeWithTag("borrow-cards-empty").assertDoesNotExist()
        read.value = options.copy(accounts = listOf(card), loaded = true)
        compose.waitForIdle()
        tap("borrow-cards-v")
        assertEquals(listOf("card v"), calls)
    }

    @Test
    fun `FR-DBT-003 closing the cards without choosing goes back to the three options`() {
        content { BorrowChoiceScreen(options.copy(loaded = true), onPerson = { calls += "person" }, onBank = {}, onCard = { calls += "card $it" }, onNewCard = { calls += "new" }) }
        tap("borrow-card")
        compose.onNodeWithTag("borrow-cards-empty").assertExists()
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("borrow-cards-empty").assertDoesNotExist()
        tap("borrow-person")
        assertEquals(listOf("person"), calls)
    }

    @Test
    fun `DEC-230 every card is offered with the credit still available on it`() {
        val card = AccountOption("v", "Visa", AccountType.CREDIT_CARD, "COP", "#000000", -300_000_00, creditLimitMinor = 2_000_000_00)
        content { BorrowChoiceScreen(options.copy(accounts = options.accounts + card, loaded = true), onPerson = {}, onBank = {}, onCard = { calls += "card $it" }, onNewCard = {}) }
        tap("borrow-card")
        compose.onNodeWithTag("borrow-cards-empty").assertDoesNotExist()
        compose.onNodeWithText("Available credit: 1.700.000 COP", useUnmergedTree = true).assertExists()
        tap("borrow-cards-v")
        assertEquals(listOf("card v"), calls)
    }

    @Test
    fun `AC-DBT-003-04 the debts show what each card owes, one touch away from its account`() {
        fun card(id: String, name: String, balance: Long) = AccountOption(id, name, AccountType.CREDIT_CARD, "COP", "#000000", balance, creditLimitMinor = 2_000_000_00)
        content { CardDebts(options.accounts + card("v", "Visa", -300_000_00) + card("m", "Master", 0), onOpen = { calls += it }) }
        compose.onNodeWithTag("card-debt-v", useUnmergedTree = true).assertExists()
        // One without debt, and accounts that are not cards, are not here.
        compose.onNodeWithTag("card-debt-m", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("card-debt-loan", useUnmergedTree = true).assertDoesNotExist()
        tap("card-debt-v")
        assertEquals(listOf("v"), calls)
    }

    @Test
    fun `DEC-230 without debts on cards there is nothing to show`() {
        content { CardDebts(options.accounts, onOpen = {}) }
        compose.onNodeWithTag("card-debts").assertDoesNotExist()
    }

    @Test
    fun `BR-DBT-015 a bank loan takes the bank, the account, the amount, the rate with its type and the term`() {
        val form = BankLoanForm()
        val banks = listOf(com.yourfinanceapp.app.core.db.CounterpartyEntity("b1", "Banco Uno", "", kind = "bank"))
        content { NewBankLoanScreen(form, options, banks, onSave = { calls += "save" }, onCreateBank = { name, created -> calls += "bank $name"; if (calls.size > 1) created() }) }
        tap("loan-bank")
        tap("loan-banks-b1")
        tap("loan-account")
        compose.onNodeWithTag("loan-accounts-loan").assertDoesNotExist()
        tap("loan-accounts-a1")
        typeAmount("loan-amount", "1200000")
        tap("loan-rate-type-namv")
        compose.onNodeWithTag("loan-rate").performTextInput("24,5%")
        compose.onNodeWithTag("loan-term").performTextInput("12")
        typeAmount("loan-insurance", "15000")
        tap("loan-bank")
        tap("loan-new-bank")
        compose.onNodeWithTag("bank-name").performTextInput("Banco Dos")
        tap("bank-save")
        // The sheet stays under the question: only a bank that was created closes it.
        compose.onNodeWithTag("bank-name").assertExists()
        tap("bank-save")
        compose.onNodeWithTag("bank-name").assertDoesNotExist()
        val input = (form.input(NumberFormat.DOT_COMMA, options) as RuleResult.Ok).value
        assertEquals("b1", input.counterpartyId)
        assertEquals(0, java.math.BigDecimal("24.5").compareTo(input.interestRate))
        assertEquals(com.yourfinanceapp.rules.interest.RateType.NAMV, input.rateType)
        assertEquals(12, input.termMonths)
        assertEquals(15_000_00L, input.insuranceMinor)
        assertEquals(1_200_000_00L, input.amountMinor)
        assertEquals(listOf("bank Banco Dos", "bank Banco Dos"), calls)
    }

    @Test
    fun `ADR-0013 debts speak the app language`() {
        content("es") { DebtsScreen(emptyList(), emptyList(), DebtFilters(), today, DebtsActions()) }
        compose.onNodeWithText("Activas").assertExists()
        compose.onNodeWithText("Sin deudas activas").assertExists()
    }
}
