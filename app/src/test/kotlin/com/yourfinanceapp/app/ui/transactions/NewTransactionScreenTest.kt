package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class NewTransactionScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val options = TransactionOptions(
        accounts = listOf(AccountOption("a1", "Wallet", AccountType.CASH, "COP", "#2e7d32", 0), AccountOption("a2", "Dollars", AccountType.SAVINGS, "USD", "#1565c0", 0)),
        categories = listOf(CategoryOption("c1", "Food › Lunch", TransactionType.EXPENSE, "cat_food"), CategoryOption("c2", "Salary", TransactionType.INCOME, "cat_salary")),
        tags = listOf(NamedOption("t1", "Trip")),
        people = listOf(NamedOption("p1", "Ana Pérez")),
    )
    private val form = TransactionForm(NumberFormat.DOT_COMMA)
    private var saves = 0
    private var newAccount = 0

    private fun show(options: TransactionOptions = this.options, language: String = "en") = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    NewTransactionScreen(form, options, onSave = { saves++ }, onNewAccount = { newAccount++ })
                }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `UI-TRX-004 UI-TRX-005 an expense is typed on the keypad and its account and category are chosen`() {
        show()
        listOf("1", "2", "+", "3").forEach { tap("key-$it") }
        compose.onNodeWithText("12+3").assertExists()
        compose.onNodeWithText("= 15,00").assertExists()
        tap("choose-account")
        tap("account-a1")
        tap("choose-category")
        compose.onNodeWithTag("category-c2").assertDoesNotExist()
        tap("category-c1")
        compose.onNodeWithText("Food › Lunch").assertExists()
        tap("key-save")
        assertEquals(1, saves)
        assertEquals("a1", form.accountId)
        assertEquals("c1", form.categoryId)
    }

    @Test
    fun `UI-TRX-004 a transfer offers from and to, and asks for the amount received between currencies`() {
        show()
        tap("type-transfer")
        tap("choose-account")
        tap("account-a1")
        tap("choose-to-account")
        compose.onNodeWithTag("to-account-a1").assertDoesNotExist()
        tap("to-account-a2")
        compose.onNodeWithTag("received").assertExists()
        assertEquals(TransactionType.TRANSFER, form.type)
    }

    @Test
    fun `UI-TRX-005 the details tab opens note, tags, payee, method and warranty`() {
        show()
        tap("details-tab")
        compose.onNodeWithTag("note").performTextInput("Lunch with Ana")
        tap("tag-t1")
        tap("method-${PaymentMethod.DEBIT_CARD.code}")
        compose.onNodeWithTag("warranty-months").performTextInput("12a")
        assertEquals("Lunch with Ana", form.note)
        assertEquals(listOf("t1"), form.tagIds.toList())
        assertEquals(PaymentMethod.DEBIT_CARD, form.method)
        assertEquals("12", form.warrantyMonths)
    }

    @Test
    fun `FR-TRX-001 without accounts the form offers to create one`() {
        show(TransactionOptions())
        tap("choose-account")
        assertEquals(1, newAccount)
    }

    @Test
    fun `ADR-0013 the form speaks the app's language`() {
        show(language = "es")
        compose.onNodeWithText("GASTO").assertExists()
        compose.onNodeWithText("Cuenta").assertExists()
    }
}
