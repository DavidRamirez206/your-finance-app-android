package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.HistoryPeriod
import com.yourfinanceapp.rules.ledger.KindFilter
import com.yourfinanceapp.rules.ledger.RollingPreset
import com.yourfinanceapp.rules.ledger.TransactionActions
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.time.CalendarUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.yourfinanceapp.app.support.PlayedTags

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HistoryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val options = TransactionOptions(
        accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#1565c0", 0), AccountOption("a2", "Bank", AccountType.CHECKING, "COP", "#2e7d32", 0)),
        tags = listOf(NamedOption("g1", "Trip")),
    )
    private val salary = TransactionRow("t1", "income", "Salary", "cat_salary", "Wallet", null, 1_000_00, "COP", "November", 0, "UTC")
    private val move = TransactionRow("t2", "transfer", null, null, "Wallet", "Bank", 200_00, "COP", null, 0, "UTC")
    private val lines = listOf(HistoryLine.Recorded(salary, 1_500_00), HistoryLine.Recorded(move, null), HistoryLine.Planned("o1", "Rent", "expense", "2026-12-15", 700_00, "COP", null))

    private var filters by mutableStateOf(HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All))
    private val opened = mutableListOf<String>()

    private var hidden = false

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hidden, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun history() = content {
        HistoryScreen(lines, filters, options, HistoryActions(onFilters = { filters = it(filters) }, onOpen = { opened += it }))
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `UI-TRX-002 each line shows its category, accounts, amount, running balance and date`() {
        history()
        compose.onNodeWithText("Salary").assertExists()
        compose.onNodeWithText("November").assertExists()
        compose.onNodeWithText("1.500 COP").assertExists()
        compose.onNodeWithText("Wallet → Bank").assertExists()
        compose.onNodeWithText("Rent").assertExists()
        compose.onNodeWithText("Planned payment").assertExists()
        tap("history-t1")
        assertEquals(listOf("t1"), opened)
    }

    @Test
    fun `UI-TRX-002 an income and an expense are told apart by their sign, and a transfer of all the accounts has none`() {
        content { HistoryScreen(lines + HistoryLine.Recorded(salary.copy(id = "t3", type = "expense", category = "Food"), null), filters, options, HistoryActions()) }
        compose.onNodeWithTag("sign-t1", useUnmergedTree = true).assertTextEquals("+")
        compose.onNodeWithTag("sign-t3", useUnmergedTree = true).assertTextEquals("−")
        compose.onNodeWithTag("sign-t2", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `AC-SET-003-01 with hidden amounts the history shows none`() {
        hidden = true
        history()
        compose.onNodeWithTag("sign-t1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Salary").assertExists()
        compose.onNodeWithText("1.500 COP").assertDoesNotExist()
    }

    @Test
    fun `FR-TRX-021 the search updates the filters while typing`() {
        history()
        tap("history-search-toggle")
        compose.onNodeWithTag("history-search").performTextInput("sal")
        assertEquals("sal", filters.query)
        tap("history-search-toggle")
        assertEquals("", filters.query)
    }

    @Test
    fun `FR-TRX-017 a rolling preset applies at once and a second tap removes it`() {
        history()
        tap("rolling-days_30")
        assertEquals(HistoryPeriod.Rolling(RollingPreset.DAYS_30), filters.period)
        tap("rolling-days_30")
        assertEquals(HistoryPeriod.All, filters.period)
    }

    @Test
    fun `FR-TRX-020 the expanded panel filters by accounts and by kind`() {
        history()
        tap("filter-handle")
        tap("kind-no_transfers")
        assertEquals(KindFilter.NO_TRANSFERS, filters.kind)
        tap("calendar-previous")
        assertEquals(HistoryPeriod.Calendar(CalendarUnit.MONTH, -1), filters.period)
        tap("filter-accounts")
        tap("filter-account-a2")
        assertEquals(setOf("a2"), filters.accountIds)
        tap("filter-account-__all__")
        assertTrue(filters.accountIds.isEmpty())
    }

    @Test
    fun `UI-TRX-001 the options turn on the running balance and the planned payments`() {
        history()
        tap("history-menu")
        tap("history-balance")
        tap("history-planned")
        assertTrue(filters.showRunningBalance)
        assertTrue(filters.showPlannedPayments)
    }

    @Test
    fun `BR-TRX-011 an older transaction offers editing note, category and tags but not deleting`() {
        val saved = mutableListOf<Triple<String?, String?, List<String>>>()
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = false)), options, PlayedTags(),
                onReclassify = { n, c, t -> saved += Triple(n, c, t) }, onDelete = {}, onClose = {})
        }
        compose.onNodeWithTag("transaction-delete").assertDoesNotExist()
        compose.onNodeWithText("There are later transactions: only its note, category and tags can change").assertExists()
        tap("transaction-edit")
        tap("add-tag")
        tap("tags-g1")
        tap("reclassify-save")
        tap("confirm-yes")
        assertEquals(listOf(Triple<String?, String?, List<String>>("November", null, listOf("g1"))), saved)
    }

    @Test
    fun `BR-TRX-010 the latest transaction can be deleted after confirming`() {
        var deleted = false
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = true, reclassify = true, delete = true)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = { deleted = true }, onClose = {})
        }
        compose.onNodeWithTag("transaction-older").assertDoesNotExist()
        tap("transaction-delete")
        tap("confirm-yes")
        assertTrue(deleted)
    }

    @Test
    fun `DEC-209 an own expense not split yet offers splitting it with friends`() {
        var split = false
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = true, reclassify = true, delete = true), TransactionFacts(splittable = true)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {}, onSplit = { split = true })
        }
        tap("transaction-split")
        assertTrue(split)
    }

    @Test
    fun `DEC-209 a transaction that cannot be split does not offer it`() {
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = true, reclassify = true, delete = true)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {}, onSplit = {})
        }
        compose.onNodeWithTag("transaction-split").assertDoesNotExist()
    }

    @Test
    fun `FR-TRX-025 the latest transaction is edited in every field, in the full form`() {
        var full = false
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = true, reclassify = true, delete = true)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {}, onFullEdit = { full = true })
        }
        tap("transaction-edit")
        assertTrue(full)
        compose.onNodeWithTag("reclassify-sheet").assertDoesNotExist()
    }

    @Test
    fun `DEC-190 an income with operating costs shows its gross amount and opens its costs one by one`() {
        val facts = TransactionFacts(grossMinor = 1_200_00, operatingCosts = listOf("Fuel" to 150_00L, "Fees" to 50_00L))
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = false), facts), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {})
        }
        tap("transaction-costs")
        compose.onNodeWithTag("costs-dialog").assertExists()
        compose.onNodeWithText("Fuel").assertExists()
        compose.onNodeWithText("Fees").assertExists()
        tap("costs-close")
        compose.onNodeWithTag("transaction-dialog").assertExists()
    }

    @Test
    fun `FR-TRX-024 the detail shows who, how, where it came from and whether it is uploaded`() {
        val facts = TransactionFacts(person = "Luis Prueba", method = "cash", installments = 3, warrantyMonths = 12, warrantyProduct = "Phone", origin = "planned_payment", pending = true)
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = false), facts), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {})
        }
        listOf("Luis Prueba", "Cash", "3", "Phone · 12 months", "Planned payment", "Pending synchronization").forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    fun `BR-ACC-045 BR-PLN-013 what pays a card or an installment says so, and that all of it is deleted`() {
        var facts by androidx.compose.runtime.mutableStateOf(TransactionFacts(origin = "installment", ofCardPayment = true))
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = true), facts), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {})
        }
        val whole = "The whole payment is deleted, and its installments go back to how they were"
        for ((origin, now) in listOf("Card payment" to facts, "Installment" to TransactionFacts(origin = "installment"))) {
            facts = now
            compose.onNodeWithText(origin).assertExists()
            tap("transaction-delete")
            compose.onNodeWithText(whole).assertExists()
            tap("confirm-no")
        }
        facts = TransactionFacts()
        tap("transaction-delete")
        compose.onNodeWithTag("confirm-no").assertExists()
        compose.onNodeWithText(whole).assertDoesNotExist()
    }

    @Test
    fun `FR-TRX-024 a line inside the detail host opens the detail of its transaction`() {
        val opened = mutableListOf<String>()
        content {
            androidx.compose.runtime.CompositionLocalProvider(LocalOpenTransaction provides { id: String -> opened += id }) {
                com.yourfinanceapp.app.ui.home.TransactionLine(salary)
            }
        }
        tap("trx-${salary.id}")
        assertEquals(listOf(salary.id), opened)
    }

    @Test
    fun `ADR-0013 the history keeps the app language`() {
        content("es") { HistoryScreen(emptyList(), HistoryFilters(period = com.yourfinanceapp.rules.ledger.HistoryPeriod.All), options, HistoryActions()) }
        compose.onNodeWithText("Sin movimientos").assertExists()
    }

    @Test
    fun `BR-TRX-030 the detail of a movement of another day also says when it was recorded`() {
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = false), TransactionFacts(recordedLater = salary.recordedAt + 86_400_000)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {})
        }
        compose.onNodeWithText("Recorded on").assertExists()
    }

    private val day = 86_400_000L
    private fun row(id: String, type: String, amount: Long, at: Long, currency: String = "COP", category: String? = "Food", worth: com.yourfinanceapp.app.ui.home.AmountIn? = null) =
        HistoryLine.Recorded(TransactionRow(id, type, category, null, "Wallet", null, amount, currency, null, at, "UTC", worth = worth), null)

    @Test
    fun `DEC-259 the history goes by days with what each one adds up to`() {
        fun local(minor: Long) = com.yourfinanceapp.app.ui.home.AmountIn(minor, "COP")
        val grouped = byDay(
            listOf(
                row("a", "income", 500_00, 2 * day), row("b", "expense", 100_00, 2 * day), row("c", "transfer", 900_00, 2 * day, category = null), row("d", "expense", 700_00, 2 * day, category = null),
                row("e", "expense", 1_00, day, "USD", worth = local(4_000_00)),
                row("f", "expense", 1_00, 0, "EUR"),
            ), "COP",
        )
        assertEquals(listOf("a" to local(400_00), "e" to local(-4_000_00), "f" to null), grouped.filterIsInstance<HistoryLine.Day>().map { it.first to it.total })
        assertEquals(9, grouped.size)
        content { HistoryScreen(grouped, filters, options, HistoryActions()) }
        compose.onNodeWithTag("day-1970-01-03").assertExists()
        compose.onNodeWithTag("day-total-1970-01-03", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("day-total-1970-01-01", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(emptyList<HistoryLine>(), byDay(emptyList(), "COP"))
    }

    @Test
    fun `DEC-259 a movement of a debt says whose it is`() {
        fun debt(id: String, type: String, lent: Boolean) = HistoryLine.Recorded(
            TransactionRow(id, type, null, null, "Wallet", null, 1_00, "COP", null, 0, "UTC", debt = com.yourfinanceapp.app.ui.home.DebtSide(lent, "Luis Gómez")), null)
        content("es") { HistoryScreen(listOf(debt("1", "expense", true), debt("2", "income", true), debt("3", "income", false), debt("4", "expense", false)), filters, options, HistoryActions()) }
        listOf("Le presté a Luis Gómez", "Luis Gómez me pagó", "Luis Gómez me prestó", "Le pagué a Luis Gómez").forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    fun `FR-TRX-030 a movement of the user can be repeated from its detail`() {
        var repeated = 0
        content {
            TransactionDialog(OpenedTransaction(salary, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = false), TransactionFacts(repeatable = true)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {}, onRepeat = { repeated++ })
        }
        tap("transaction-repeat")
        assertEquals(1, repeated)
    }

    @Test
    fun `FR-TRX-031 a refund says of what it is and leads to its expense`() {
        val back = salary.copy(category = "Ropa", back = "refund")
        var seen: String? = null
        content("es") {
            HistoryScreen(listOf(HistoryLine.Recorded(back.copy(id = "r1"), null), HistoryLine.Recorded(back.copy(id = "r2", back = "cashback"), null)), filters, options, HistoryActions())
            TransactionDialog(OpenedTransaction(back, null, emptyList(), TransactionActions(fullEdit = false, reclassify = false, delete = true), TransactionFacts(origin = "refund", refundOf = "e1")), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {}, onOpen = { seen = it })
        }
        compose.onNodeWithText("Cashback · Ropa").assertExists()
        compose.onNodeWithTag("transaction-refund").assertDoesNotExist()
        tap("transaction-refund-of")
        assertEquals("e1", seen)
    }

    @Test
    fun `AC-TRX-031-01 the detail of an expense offers the refund and says what was spent`() {
        var asked = 0
        val shoes = salary.copy(type = "expense", category = "Ropa", amountMinor = 100_000_00)
        content("es") {
            TransactionDialog(OpenedTransaction(shoes, null, emptyList(), TransactionActions(fullEdit = false, reclassify = true, delete = false), TransactionFacts(refundedMinor = 40_000_00, refundableMinor = 60_000_00)), options, PlayedTags(),
                onReclassify = { _, _, _ -> }, onDelete = {}, onClose = {}, onRefund = { asked++ })
        }
        compose.onNodeWithText("Te devolvieron").assertExists()
        compose.onNodeWithText("60.000 COP").assertExists()
        tap("transaction-refund")
        assertEquals(1, asked)
    }

    @Test
    fun `AC-TRX-031-03 the refund asks how much, up to what is left, and of a card whether it is cashback`() {
        val sent = mutableListOf<Pair<Long, Boolean>>()
        content("es") { RefundSheet(RefundTarget("e1", 60_000_00, "COP", "Visa", onCard = true, pendingInstallments = true), { minor, cashback -> sent += minor to cashback }, {}) }
        compose.onNodeWithTag("refund-installments").assertExists()
        tap("refund-save")
        assertTrue(sent.isEmpty())
        tap("refund-all")
        tap("refund-save")
        tap("refund-kind-cashback")
        tap("refund-kind-refund")
        compose.onNodeWithTag("refund-all").assertExists()
        tap("refund-kind-cashback")
        compose.onNodeWithTag("refund-all").assertDoesNotExist()
        tap("refund-save")
        assertEquals(listOf(60_000_00L to false, 60_000_00L to true), sent)
    }
}
