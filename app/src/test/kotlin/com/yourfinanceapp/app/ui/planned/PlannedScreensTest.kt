package com.yourfinanceapp.app.ui.planned

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.planned.domain.ConfirmationProposal
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.CategoryOption
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.DayOfWeek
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
import com.yourfinanceapp.app.support.PlayedTags

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PlannedScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val options = TransactionOptions(
        accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 0)),
        categories = listOf(CategoryOption("rent", "Rent", TransactionType.EXPENSE, "cat_home_rent"), CategoryOption("pay", "Salary", TransactionType.INCOME, "cat_income_salary")),
    )
    private val today = LocalDate.of(2026, 12, 10)
    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language)) {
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
    fun `FR-PLN-002 the list shows each planned payment with its next date and creates a new one`() {
        val rows = listOf(PlannedRow("p1", "Rent", "expense", 900_000_00, "COP", "cat_home_rent", "Wallet", LocalDate.of(2026, 12, 15), recurring = true, installment = false))
        content { PlannedListScreen(rows, "", {}, onOpen = { calls += "open $it" }, onNew = { calls += "new" }) }
        compose.onNodeWithText("Recurring · Wallet").assertExists()
        tap("planned-p1")
        tap("planned-new")
        assertEquals(listOf("open p1", "new"), calls)
    }

    @Test
    fun `FR-PLN-005 FR-PLN-008 due occurrences and the next one can be confirmed or skipped`() {
        val p = PlannedPaymentEntity("p1", "expense", "Rent", "rent", "a1", 900_000_00, "COP", "bank_transfer", frequency = "recurring", paymentDate = "2026-11-05",
            recUnit = "month", recEvery = 1, recMonthlyMode = "by_day", recMonthDay = 5, recEnd = "never")
        val pending = listOf(OccurrenceEntity("o1", "p1", "2026-12-05"), OccurrenceEntity("o2", "p1", "2027-01-05"), OccurrenceEntity("o3", "p1", "2027-02-05"))
        content {
            PlannedDetailScreen(PlannedDetail(p, "Rent", "cat_home_rent", "Wallet", null, emptyList(), pending), today,
                PlannedDetailActions(onConfirm = { calls += "confirm $it" }, onSkip = { calls += "skip $it" }, onEdit = { calls += "edit" }))
        }
        compose.onNodeWithText("Overdue").assertExists()
        compose.onNodeWithText("Every 1 month · Day 5").assertExists()
        compose.onNodeWithTag("confirm-o3").assertDoesNotExist()
        tap("confirm-o1")
        tap("skip-o2")
        tap("planned-edit")
        assertEquals(listOf("confirm o1", "skip o2", "edit"), calls)
    }

    @Test
    fun `BR-PLN-011 an installment is neither edited nor deleted from its planned payment`() {
        val p = PlannedPaymentEntity("p2", "expense", "TV 1/12", "rent", "a1", 100_00, "COP", "credit_card", paymentDate = "2026-12-20", installmentPlanId = "plan")
        content { PlannedDetailScreen(PlannedDetail(p, null, null, "Visa", null, emptyList(), emptyList()), today, PlannedDetailActions()) }
        compose.onNodeWithTag("planned-edit").assertDoesNotExist()
        compose.onNodeWithTag("planned-delete").assertDoesNotExist()
    }

    @Test
    fun `FR-PLN-005 the confirmed amount can be adjusted, and an unchanged one is sent as planned`() {
        val sent = mutableListOf<Long?>()
        content { ConfirmOccurrenceSheet(ConfirmationProposal(true, 900_000_00), "COP", onConfirm = { sent += it }, onDismiss = {}) }
        tap("occurrence-confirm")
        typeAmount("occurrence-amount", "950000")
        tap("occurrence-confirm")
        assertEquals(listOf<Long?>(null, 950_000_00), sent)
    }

    @Test
    fun `UI-CPT-001 UI-TAG-001 a person and a tag can be created from the planned payment form`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { paymentDate = LocalDate.of(2026, 12, 14) }
        val people = mutableListOf<String>()
        val tags = PlayedTags()
        content { EditPlannedScreen(form, options, onSave = {}, tags = tags, onCreatePerson = { people += it.first }) }
        tap("pln-person")
        tap("pln-person-new")
        compose.onNodeWithTag("person-first", useUnmergedTree = true).performTextInput("Ana")
        tap("person-sheet-save")
        assertEquals(listOf("Ana"), people)
        tap("add-tag")
        if (options.tags.isNotEmpty()) tap("tags-new")
        compose.onNodeWithTag("tag-name", useUnmergedTree = true).performTextInput("Hogar")
        tap("tag-sheet-save")
        tap("confirm-yes")
        assertEquals("Hogar", tags.created.single().name)
        assertEquals(listOf("new-1"), form.tagIds.toList())
    }

    @Test
    fun `UI-PLN-001 the form switches type, and the weekly recurrence keeps at least one day`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { categoryId = "rent"; paymentDate = LocalDate.of(2026, 12, 14) }
        content { EditPlannedScreen(form, options, onSave = { calls += "save" }, tags = PlayedTags()) }
        tap("pln-type-income")
        assertNull(form.categoryId)
        tap("pln-recurring")
        tap("rec-weekly")
        assertEquals(listOf(DayOfWeek.MONDAY), form.recurrence.weekdays.toList())
        tap("rec-day-monday")
        assertEquals(listOf(DayOfWeek.MONDAY), form.recurrence.weekdays.toList())
        tap("rec-day-friday")
        tap("rec-every-more")
        tap("rec-end-count")
        tap("rec-done")
        val spec = form.recurrence.spec()
        assertEquals(RecurrenceSpec.mask(listOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)), spec.weekdays)
        assertEquals(2, spec.every)
        assertEquals("after_count", spec.end)
        assertEquals(12, spec.count)
        // The rules accept what the form sends: a recurring payment can be saved (BR-PLN-004, BR-PLN-005).
        assertTrue(com.yourfinanceapp.rules.planned.PlannedPayments.build(spec) is com.yourfinanceapp.rules.RuleResult.Ok)
        tap("pln-save")
        assertEquals(listOf("save"), calls)
    }

    @Test
    fun `DEC-206 up to three reminders are chosen, a fourth is refused with the hint, and none clears them`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { categoryId = "rent"; paymentDate = LocalDate.of(2026, 12, 14) }
        content { EditPlannedScreen(form, options, onSave = {}, tags = PlayedTags()) }
        listOf("one_week", "one_day", "same_day", "three_days").forEach { tap("pln-reminder-$it") }
        assertEquals(listOf("one_week", "one_day", "same_day"), form.reminders.toList())
        compose.onNodeWithText("Up to 3 reminders").assertExists()
        tap("pln-reminder-one_day")
        assertEquals(listOf("one_week", "same_day"), form.reminders.toList())
        form.accountId = "a1"; form.amount = "100"
        assertEquals(listOf("one_week", "same_day"), (form.input(options) as RuleResult.Ok).value.reminders)
        tap("pln-reminder-none")
        assertTrue(form.reminders.isEmpty())
        // A planned payment saved by an older version keeps its single reminder.
        form.fill(PlannedPaymentEntity("p1", "expense", "Rent", "rent", "a1", 100, "COP", "cash", paymentDate = "2026-12-30", reminder = "three_days"), emptyList())
        assertEquals(listOf("three_days"), form.reminders.toList())
    }

    @Test
    fun `BR-PLN-005 a monthly day after the 28th warns about shorter months`() {
        val r = RecurrenceDraft().apply { startOn(LocalDate.of(2026, 12, 28)) }
        content { RecurrenceSheet(r) {} }
        compose.onNodeWithTag("rec-warning").assertDoesNotExist()
        tap("rec-month-day-more")
        compose.onNodeWithTag("rec-warning").assertExists()
        tap("rec-mode-weekday")
        tap("rec-ordinal-2")
        val spec = r.spec()
        assertEquals("by_ordinal_weekday", spec.monthlyMode)
        assertEquals(2, spec.ordinal)
        assertNull(spec.monthDay)
        assertFalse(r.warnsShortMonths)
    }

    @Test
    fun `FR-PLN-001 the form gives the input with the account currency, or says what is missing`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { name = " Rent "; amount = "900.000,5"; paymentDate = LocalDate.of(2027, 1, 5) }
        assertEquals("BR-TRX-002", (form.input(options) as RuleResult.Rejected).violation.ruleId)
        form.accountId = "a1"; form.categoryId = "rent"
        val input = (form.input(options) as RuleResult.Ok).value
        assertEquals("Rent", input.name)
        assertEquals(90_000_050L, input.amountMinor)
        assertEquals("COP", input.currency)
        assertNull(input.recurrence)
        form.amount = "1,234"
        assertTrue(form.input(options) is RuleResult.Rejected)
    }

    @Test
    fun `FR-PLN-003 a planned payment is filled back with its recurrence`() {
        val form = PlannedForm(NumberFormat.COMMA_DOT)
        form.fill(PlannedPaymentEntity("p1", "income", "Salary", "pay", "a1", 5_000_000_00, "COP", "bank_transfer", frequency = "recurring", paymentDate = "2026-12-30",
            recUnit = "month", recEvery = 1, recMonthlyMode = "by_ordinal_weekday", recOrdinal = 4, recWeekday = 5, recEnd = "until_date", recUntil = "2027-12-31"), listOf("t1"))
        assertEquals(TransactionType.INCOME, form.type)
        assertEquals("5000000.00", form.amount)
        assertTrue(form.recurring)
        assertEquals(DayOfWeek.FRIDAY, form.recurrence.weekday)
        assertEquals(LocalDate.of(2027, 12, 31), form.recurrence.untilDate)
        assertEquals(listOf("t1"), form.tagIds.toList())
    }

    @Test
    fun `ADR-0013 the recurrence speaks the app language`() {
        content("es") { RecurrenceSheet(RecurrenceDraft()) {} }
        compose.onNodeWithText("Mensual").assertExists()
        compose.onNodeWithText("Para siempre").assertExists()
    }

    @Test
    fun `BR-PLN-004 every recurrence the form can make is accepted by the rules`() {
        val draft = RecurrenceDraft()
        listOf("day", "week", "month", "year").forEach { unit ->
            listOf("by_day", "by_ordinal_weekday").forEach { mode ->
                listOf("never", "until_date", "after_count").forEach { end ->
                    draft.unit = unit; draft.monthlyMode = mode; draft.end = end; draft.untilDate = java.time.LocalDate.of(2027, 12, 31)
                    draft.startOn(java.time.LocalDate.of(2027, 1, 15))
                    val result = com.yourfinanceapp.rules.planned.PlannedPayments.build(draft.spec())
                    assertTrue("$unit $mode $end: $result", result is com.yourfinanceapp.rules.RuleResult.Ok)
                }
            }
        }
    }

}
