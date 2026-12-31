package com.yourfinanceapp.app.ui.planned

import com.yourfinanceapp.app.ui.currencies.LocalRates
import com.yourfinanceapp.app.ui.common.Notice
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.support.PlayedRates
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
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
import com.yourfinanceapp.rules.ledger.PaymentMethod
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
    private val told = mutableListOf<Int>()

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language), LocalRates provides PlayedRates("COP" to "4000"),
                LocalNotice provides Notice { text, _, _ -> told += text }) {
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
    fun `FR-PLN-002 without planned payments the list offers the first one`() {
        content { PlannedListScreen(emptyList(), "", {}, onOpen = {}, onNew = { calls += "new" }) }
        tap("planned-empty-new")
        assertEquals(listOf("new"), calls)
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
    fun `AC-PLN-002-03 the detail of a plan says the next amount and that of each date`() {
        val p = PlannedPaymentEntity("p2", "expense", "TV", "rent", "a1", 124_000_00, "COP", "bank_transfer", paymentDate = "2026-12-20", installmentPlanId = "plan")
        val pending = listOf(122_000_00L to "2027-01-20", 120_000_00L to "2027-02-20").mapIndexed { i, (amount, due) -> OccurrenceEntity("o$i", "p2", due, principalMinor = 100_000_00, interestMinor = amount - 100_000_00) }
        content { PlannedDetailScreen(PlannedDetail(p, null, null, "Visa", null, emptyList(), pending), today, PlannedDetailActions()) }
        compose.onAllNodesWithText("122.000 COP", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText("120.000 COP", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("124.000 COP", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `BR-PLN-011 an installment is neither edited nor deleted from its planned payment`() {
        val p = PlannedPaymentEntity("p2", "expense", "TV 1/12", "rent", "a1", 100_00, "COP", "credit_card", paymentDate = "2026-12-20", installmentPlanId = "plan")
        content { PlannedDetailScreen(PlannedDetail(p, null, null, "Visa", null, emptyList(), emptyList()), today, PlannedDetailActions()) }
        compose.onNodeWithTag("planned-edit").assertDoesNotExist()
        compose.onNodeWithTag("planned-delete").assertDoesNotExist()
    }

    @Test
    fun `AC-PLN-005-01 the confirmed amount can be adjusted, and an unchanged one is sent as planned`() {
        val sent = mutableListOf<OccurrencePayment>()
        content { ConfirmOccurrenceSheet("o1", 900_000_00, "COP", "COP", onConfirm = { sent += it }, onDismiss = {}) }
        compose.onNodeWithTag("occurrence-converted").assertDoesNotExist()
        tap("occurrence-confirm")
        typeAmount("occurrence-amount", "950000")
        tap("occurrence-confirm")
        assertEquals(listOf(OccurrencePayment("o1"), OccurrencePayment("o1", amountMinor = 950_000_00)), sent)
    }

    @Test
    fun `AC-PLN-005-11 AC-PLN-005-12 an amount planned in another currency is adjusted in it, and says what is recorded`() {
        val sent = mutableListOf<OccurrencePayment>()
        content { ConfirmOccurrenceSheet("o1", 100_00, "USD", "COP", onConfirm = { sent += it }, onDismiss = {}) }
        compose.onNodeWithTag("occurrence-converted-amount", useUnmergedTree = true).assertTextEquals("Recorded as 400.000 COP")
        compose.onNodeWithTag("occurrence-converted-rate", useUnmergedTree = true).assertTextContains("1 USD = 4.000 COP", substring = true)
        tap("occurrence-confirm")
        typeAmount("occurrence-amount", "110")
        compose.onNodeWithTag("occurrence-converted-amount", useUnmergedTree = true).assertTextEquals("Recorded as 440.000 COP")
        tap("occurrence-confirm")
        assertEquals(listOf(OccurrencePayment("o1", amountMinor = 400_000_00), OccurrencePayment("o1", amountMinor = 440_000_00, plannedMinor = 110_00)), sent)
    }

    @Test
    fun `BR-PLN-010 without a stored rate an amount planned in another currency is not recorded, and it is said why`() {
        val sent = mutableListOf<OccurrencePayment>()
        content { ConfirmOccurrenceSheet("o1", 100_00, "EUR", "COP", onConfirm = { sent += it }, onDismiss = {}) }
        compose.onNodeWithTag("occurrence-converted-problem", useUnmergedTree = true).assertExists()
        tap("occurrence-confirm")
        assertTrue(sent.isEmpty())
        assertEquals(listOf(com.yourfinanceapp.app.R.string.trx_no_rate), told)
    }

    private val payers = listOf(
        AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 100_000_00), AccountOption("a2", "Checking", AccountType.CHECKING, "COP", "#2e7d32", 1_000_000_00),
        AccountOption("a3", "Dollars", AccountType.SAVINGS, "USD", "#1565c0", 1_000_00),
    )

    private fun pay(accounts: List<AccountOption>, interest: Long = 24_000_00): MutableList<OccurrencePayment> = mutableListOf<OccurrencePayment>().also { sent ->
        content { PayInstallmentSheet("o1", 400_000_00, interest, "COP", accounts, onConfirm = { sent += it }, onDismiss = {}) }
    }

    @Test
    fun `AC-PLN-005-04 an installment says its principal and interest and offers first an account that can pay it`() {
        val sent = pay(payers)
        compose.onNodeWithText("424.000 COP").assertExists()
        compose.onNodeWithText("400.000 COP").assertExists()
        compose.onNodeWithText("24.000 COP").assertExists()
        // "Wallet" does not reach it; "Checking" does.
        compose.onNodeWithText("Account that pays: Checking").assertExists()
        compose.onNodeWithTag("installment-converted").assertDoesNotExist()
        tap("installment-confirm")
        assertEquals(listOf(OccurrencePayment("o1", payingAccountId = "a2")), sent)
    }

    @Test
    fun `AC-PLN-005-03 an installment is not paid with an account that does not reach it`() {
        val sent = pay(payers)
        tap("installment-account")
        tap("installment-accounts-a1")
        compose.onNodeWithTag("installment-short", useUnmergedTree = true).assertExists()
        tap("installment-confirm")
        assertTrue(sent.isEmpty())
        assertEquals(listOf(com.yourfinanceapp.app.R.string.msg_c_insufficient_balance), told)
    }

    @Test
    fun `AC-PLN-005-10 from an account in another currency each part is converted at the rate of the day`() {
        val sent = pay(payers)
        tap("installment-account")
        tap("installment-accounts-a3")
        compose.onNodeWithTag("installment-converted-amount", useUnmergedTree = true).assertTextEquals("106,00 USD leave the account")
        tap("installment-confirm")
        assertEquals(listOf(OccurrencePayment("o1", payingAccountId = "a3", principalMinor = 100_00, interestMinor = 6_00)), sent)
    }

    @Test
    fun `BR-ACC-016 without interest only the principal leaves`() {
        val sent = pay(payers, interest = 0)
        tap("installment-account")
        tap("installment-accounts-a3")
        tap("installment-confirm")
        assertEquals(100_00L to 0L, sent.single().principalMinor to sent.single().interestMinor)
    }

    @Test
    fun `BR-PLN-010 an interest below a cent in the account's currency is refused`() {
        val sent = pay(payers, interest = 10_00)
        tap("installment-account")
        tap("installment-accounts-a3")
        compose.onNodeWithTag("installment-converted-problem", useUnmergedTree = true).assertExists()
        tap("installment-confirm")
        assertTrue(sent.isEmpty())
        assertEquals(listOf(com.yourfinanceapp.app.R.string.cur_less_than_cent), told)
    }

    @Test
    fun `BR-ACC-016 without an account that can pay the user is told what is missing`() {
        val sent = pay(emptyList())
        tap("installment-account")
        tap("installment-confirm")
        assertTrue(sent.isEmpty())
        assertEquals(List(2) { com.yourfinanceapp.app.R.string.pln_pay_no_account }, told)
    }

    @Test
    fun `BR-ACC-016 with accounts only in other currencies none is chosen for the user`() {
        val sent = pay(payers.filter { it.currency == "USD" })
        tap("installment-confirm")
        assertTrue(sent.isEmpty())
        assertEquals(listOf(com.yourfinanceapp.app.R.string.msg_c_account_missing), told)
    }

    @Test
    fun `AC-PLN-001-09 a payment is planned in any currency and says what it would be today in the account's`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { accountId = "a1" }
        content { EditPlannedScreen(form, options, onSave = {}, tags = PlayedTags(), people = com.yourfinanceapp.app.support.PlayedPeople(), cards = com.yourfinanceapp.app.support.PlayedCards()) }
        compose.onNodeWithTag("pln-converted").assertDoesNotExist()
        form.typeIn("COP", options)
        assertNull(form.typedIn)
        form.typeIn("USD", options)
        typeAmount("pln-amount", "10")
        compose.onNodeWithTag("pln-converted-amount", useUnmergedTree = true).assertTextEquals("With today's rate: 40.000 COP")
        // An expense split among members stays in the account's currency (FR-PLN-009).
        assertEquals("USD", form.currency(options))
    }

    @Test
    fun `UI-CPT-001 UI-TAG-001 a person and a tag can be created from the planned payment form`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { paymentDate = LocalDate.of(2026, 12, 14) }
        val people = com.yourfinanceapp.app.support.PlayedPeople()
        val tags = PlayedTags()
        content { EditPlannedScreen(form, options, onSave = {}, tags = tags, people = people, cards = com.yourfinanceapp.app.support.PlayedCards()) }
        tap("pln-person")
        tap("pln-person-new")
        compose.onNodeWithTag("person-first", useUnmergedTree = true).performTextInput("Ana")
        tap("person-sheet-save")
        tap("contact-once")
        assertEquals(listOf("Ana" to false), people.created.map { it.first.first to it.second })
        assertEquals("person-1", form.personId)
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
        content { EditPlannedScreen(form, options, onSave = { calls += "save" }, tags = PlayedTags(), people = com.yourfinanceapp.app.support.PlayedPeople(), cards = com.yourfinanceapp.app.support.PlayedCards()) }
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
    fun `BR-PLN-004 the recurrence goes with the payment date until the user chooses its days`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { paymentDate = LocalDate.of(2026, 12, 29) }
        content { EditPlannedScreen(form, options, onSave = {}, tags = PlayedTags(), people = com.yourfinanceapp.app.support.PlayedPeople(), cards = com.yourfinanceapp.app.support.PlayedCards()) }
        tap("pln-recurring")
        tap("rec-done")
        // Tuesday the 29th, the last of the month; the date moves to Tuesday, January 5.
        form.payOn(LocalDate.of(2027, 1, 5))
        assertEquals(5, form.recurrence.monthDay)
        assertEquals(DayOfWeek.TUESDAY to 1, form.recurrence.weekday to form.recurrence.ordinal)
        form.payOn(LocalDate.of(2027, 1, 13))
        assertEquals(listOf(DayOfWeek.WEDNESDAY), form.recurrence.weekdays.toList())
        assertEquals(DayOfWeek.WEDNESDAY to 2, form.recurrence.weekday to form.recurrence.ordinal)
        // Once the user says the day, neither the date nor opening the recurrence again changes it.
        form.recurrence.monthDay = 15
        form.payOn(LocalDate.of(2027, 1, 14))
        tap("pln-one-time")
        tap("pln-recurring")
        tap("rec-done")
        assertEquals(15, form.recurrence.monthDay)
        assertTrue(form.recurring)
    }

    @Test
    fun `DEC-206 up to three reminders are chosen, a fourth is refused with the hint, and none clears them`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { categoryId = "rent"; paymentDate = LocalDate.of(2026, 12, 14) }
        content { EditPlannedScreen(form, options, onSave = {}, tags = PlayedTags(), people = com.yourfinanceapp.app.support.PlayedPeople(), cards = com.yourfinanceapp.app.support.PlayedCards()) }
        // DEC-259: a new one reminds on its day unless the user says otherwise.
        assertEquals(listOf("same_day"), form.reminders.toList())
        tap("pln-reminder-same_day")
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
    fun `BR-PLN-004 a monthly day after the 28th tells that the months without it are paid on their last day`() {
        val r = RecurrenceDraft().apply { startOn(LocalDate.of(2026, 12, 28)) }
        content { RecurrenceSheet(r) {} }
        compose.onNodeWithTag("rec-warning").assertDoesNotExist()
        tap("rec-month-day-more")
        compose.onNodeWithText("Months without this day are paid on their last day").assertExists()
        tap("rec-mode-weekday")
        tap("rec-ordinal-2")
        val spec = r.spec()
        assertEquals("by_ordinal_weekday", spec.monthlyMode)
        assertEquals(2, spec.ordinal)
        assertNull(spec.monthDay)
        assertFalse(r.warnsShortMonths)
    }

    @Test
    fun `FR-PLN-007 changing the number of an option chooses it, and until is chosen with its day`() {
        val r = RecurrenceDraft().apply { startOn(LocalDate.of(2026, 12, 14)) }
        content { RecurrenceSheet(r) {} }
        tap("rec-count-less")
        assertEquals("after_count" to 11, r.end to r.count)
        tap("rec-end-never")
        assertEquals("never", r.end)
        // Closed without a day, nothing changes.
        tap("rec-end-until")
        compose.onNodeWithText("Cancel").performClick()
        assertEquals("never" to null, r.end to r.untilDate)
        tap("rec-end-until")
        compose.onAllNodesWithText("Save").onLast().performClick()
        assertEquals("until_date" to LocalDate.now().plusMonths(12), r.end to r.untilDate)
        tap("rec-mode-weekday")
        tap("rec-weekday-friday")
        assertEquals("by_ordinal_weekday" to DayOfWeek.FRIDAY, r.spec().let { it.monthlyMode to r.weekday })
        tap("rec-mode-day")
        assertEquals("by_day", r.monthlyMode)
        tap("rec-mode-weekday")
        tap("rec-month-day-more")
        assertEquals("by_day" to 15, r.monthlyMode to r.monthDay)
        // A screen reader tells which days are chosen (NFR-A11Y-001).
        tap("rec-weekly")
        compose.onNodeWithTag("rec-day-monday").assertIsOn()
        compose.onNodeWithTag("rec-day-friday").assertIsOff()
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


    @Test
    fun `AC-PLN-012-01 another account is chosen while confirming, with how it is paid there`() {
        val sent = mutableListOf<OccurrencePayment>()
        val accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 1_000_00), AccountOption("a2", "Savings", AccountType.SAVINGS, "COP", "#2e7d32", 900_000_00, debitCards = listOf(com.yourfinanceapp.app.ui.transactions.DebitCardOption("d1", "Debit"))))
        content { ConfirmOccurrenceSheet("o1", 100_000_00, "COP", "COP", onConfirm = { sent += it }, onDismiss = {}, plannedAccountId = "a1", plannedMethod = PaymentMethod.CASH, accounts = accounts) }
        compose.onNodeWithTag("occurrence-short", useUnmergedTree = true).assertExists()
        tap("occurrence-account")
        tap("occurrence-accounts-a2")
        compose.onNodeWithTag("occurrence-short", useUnmergedTree = true).assertDoesNotExist()
        tap("occurrence-method-debit_card")
        tap("occurrence-confirm")
        assertEquals(listOf(OccurrencePayment("o1", from = "a2", method = PaymentMethod.DEBIT_CARD, debitCardId = "d1")), sent)
    }

    @Test
    fun `AC-PLN-013-03 a planned transfer says what arrives in another currency`() {
        val sent = mutableListOf<OccurrencePayment>()
        val from = AccountOption("a1", "Checking", AccountType.CHECKING, "USD", "#2e7d32", 900_000_00)
        content { ConfirmOccurrenceSheet("o1", 100_00, "USD", "USD", onConfirm = { sent += it }, onDismiss = {}, type = TransactionType.TRANSFER, plannedAccountId = "a1", accounts = listOf(from),
            destination = AccountOption("a2", "Pesos", AccountType.SAVINGS, "COP", "#2e7d32", 0)) }
        compose.onNodeWithText("Pesos").assertExists()
        compose.onNodeWithTag("occurrence-arrives-amount", useUnmergedTree = true).assertTextEquals("400.000 COP arrive")
        tap("occurrence-confirm")
        assertEquals(listOf(OccurrencePayment("o1", arrivesMinor = 400_000_00)), sent)
    }

    @Test
    fun `AC-PLN-013-01 the form of a planned transfer asks for two accounts and neither category nor method`() {
        val two = options.copy(accounts = options.accounts + AccountOption("a2", "Savings", AccountType.SAVINGS, "COP", "#2e7d32", 0) + AccountOption("c1", "Visa", AccountType.CREDIT_CARD, "COP", "#2e7d32", 0))
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { name = "Savings"; amount = "200000"; accountId = "c1"; categoryId = "rent" }
        form.choose(TransactionType.TRANSFER, two)
        // A card does not lend for a transfer that repeats.
        assertEquals("a1", form.accountId)
        assertEquals(listOf("a1", "a2"), form.sources(two).map { it.id })
        assertEquals("BR-TRX-002", (form.input(two) as RuleResult.Rejected).violation.ruleId)
        form.destinationId = "a2"
        val input = (form.input(two) as RuleResult.Ok).value
        assertEquals(listOf("a1", "a2", null, null), listOf(input.accountId, input.destinationAccountId, input.categoryId, input.paymentMethod))
        form.choose(TransactionType.EXPENSE, two)
        assertNull(form.destinationId)
    }

    @Test
    fun `AC-DBT-020-01 an installment with insurance says it, and its account has to reach it too`() {
        val sent = mutableListOf<OccurrencePayment>()
        content { PayInstallmentSheet("o1", 60_000_00, 30_000_00, "COP", payers, onConfirm = { sent += it }, onDismiss = {}, insuranceMinor = 15_000_00) }
        compose.onNodeWithText("105.000 COP").assertExists()
        compose.onNodeWithText("15.000 COP").assertExists()
        // "Wallet", with 100,000.00, does not reach it.
        compose.onNodeWithText("Account that pays: Checking").assertExists()
        tap("installment-confirm")
        assertEquals(listOf(OccurrencePayment("o1", payingAccountId = "a2")), sent)
    }
}
