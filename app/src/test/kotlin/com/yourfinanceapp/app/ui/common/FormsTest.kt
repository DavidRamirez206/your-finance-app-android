package com.yourfinanceapp.app.ui.common

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.ui.accounts.AccountForm
import com.yourfinanceapp.app.ui.catalog.CategoryForm
import com.yourfinanceapp.app.ui.debts.BankLoanForm
import com.yourfinanceapp.app.ui.debts.DebtForm
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.app.ui.planned.PlannedForm
import com.yourfinanceapp.app.ui.planning.BudgetForm
import com.yourfinanceapp.app.ui.planning.GoalForm
import com.yourfinanceapp.app.ui.shell.BackGuard
import com.yourfinanceapp.app.ui.shell.GuardBack
import com.yourfinanceapp.app.ui.shell.LocalBackGuard
import com.yourfinanceapp.app.ui.transactions.AmountTarget
import com.yourfinanceapp.app.ui.transactions.TransactionForm
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OperatingCost
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.DayOfWeek
import java.time.LocalDate

/** BR-SET-001: nothing typed is lost when the phone turns, the mode changes, the app locks or the system closes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FormsTest {
    @get:Rule
    val compose = createComposeRule()

    private val format = NumberFormat.DOT_COMMA
    private val day = LocalDate.of(2026, 3, 10)

    /** Every form of the app, empty and with something in every kind of field. */
    private val forms: List<Pair<() -> Any, Any>> = listOf(
        { TransactionForm(format) } to TransactionForm(format).apply {
            choose(TransactionType.INCOME); target = AmountTarget.GROSS; key("5"); accountId = "a"; categoryId = "c"; note = "Salary"
            tagIds.add("t"); personId = "p"; method = PaymentMethod.CASH; costs.add(OperatingCost("Tax", 100))
        },
        { TransactionForm(format) } to TransactionForm(format).apply {
            fill(TransactionEntity(id = "t", type = "expense", amountMinor = 317, currency = "USD", accountId = "a", categoryId = "c", paymentMethod = "cash", recordedAt = 0, recordedZone = "UTC", originalAmountMinor = 1_300_000, originalCurrency = "COP"), listOf("t"))
            installments = 6; warrantyMonths = "24"; warrantyProduct = "Phone"
        },
        { AccountForm(format) } to AccountForm(format).apply { id = "a"; name = "Visa"; type = AccountType.CREDIT_CARD; rateType = RateType.NAMV; creditLimit = "100"; minAlert = true },
        { BudgetForm(format) } to BudgetForm(format).apply { name = "Food"; start = day; amount = "10"; categoryIds.add("c"); tagIds.add("t"); tendency = true },
        { GoalForm(format) } to GoalForm(format).apply { name = "Trip"; date = day; accountIds.add("a") },
        { PlannedForm(format) } to PlannedForm(format).apply {
            name = "Rent"; typedIn = "USD"; paymentDate = day; reminders.add("1d"); recurring = true; split = PlanSplit.PER_PERSON; perPerson["u"] = "50"
            recurrence.unit = "week"; recurrence.weekdays.add(DayOfWeek.FRIDAY); recurrence.untilDate = day
        },
        { DebtForm(DebtKind.LENT) } to DebtForm(DebtKind.LENT).apply { personId = "p"; amount = "20"; dueDate = null; automaticNote = false },
        { BankLoanForm() } to BankLoanForm().apply { bankId = "b"; rateType = RateType.MV; term = "12" },
        { CategoryForm(id = "c", type = "income") } to CategoryForm(id = "c", type = "income").apply { name = "Tutoring"; nature = "need"; icon = "cat_income_salary"; serveForBoth() },
    )

    @Test
    fun `BR-SET-001 every form gets back what it held, also after the system closed the app`() {
        forms.forEach { (empty, filled) ->
            val held = FormFields.read(filled)
            // As the system stores it when it closes the app: written out and read again.
            val bytes = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(held) }.toByteArray()
            @Suppress("UNCHECKED_CAST")
            val back = ObjectInputStream(ByteArrayInputStream(bytes)).readObject() as Map<String, Any?>
            val fresh = empty()
            assertNotEquals(filled.javaClass.simpleName, held, FormFields.read(fresh))
            FormFields.write(fresh, back)
            assertEquals(filled.javaClass.simpleName, held, FormFields.read(fresh))
        }
    }

    @Test
    fun `BR-SET-001 what is not kept leaves the field as it is`() {
        val form = BankLoanForm().apply { term = "12"; note = "Car" }
        FormFields.write(form, mapOf("term\$delegate" to "24"))
        assertEquals("24", form.term)
        assertEquals("Car", form.note)
    }

    @Test
    fun `AC-SET-001-06 turning the phone keeps what was typed over the stored values, and it still counts as typed`() {
        val tester = StateRestorationTester(compose)
        val guard = BackGuard()
        var fills = 0
        lateinit var form: GoalForm
        tester.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalBackGuard provides guard) {
                form = rememberForm(format) { GoalForm(format) }
                FillOnce("g") { fills++; form.name = "Trip" }
                GuardBack(form)
            }
        }
        compose.waitForIdle()
        assertEquals("Trip", form.name)
        guard.touched()
        assertFalse(guard.dirty())
        form.name = "Trip to Cartagena"
        val before = form
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertTrue(before !== form)
        assertEquals("Trip to Cartagena", form.name)
        assertEquals(1, fills)
        assertTrue(guard.dirty())
    }

    @Test
    fun `AC-SET-006-09 the app lock covers a form without emptying it`() {
        var locked by mutableStateOf(false)
        lateinit var form: TransactionForm
        compose.setContent {
            val shown = rememberSaveableStateHolder()
            if (!locked) shown.SaveableStateProvider("shell") { form = rememberForm(format) { TransactionForm(format) } }
        }
        compose.waitForIdle()
        "3500".forEach { form.key(it.toString()) }
        locked = true
        compose.waitForIdle()
        locked = false
        compose.waitForIdle()
        assertEquals("3500", form.amount)
    }
}
