package com.yourfinanceapp.app.ui.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.support.PlayedRates
import com.yourfinanceapp.app.support.PlayedTags
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.currencies.LocalRates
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

    private val rates = PlayedRates("COP" to "4000")
    private val created = mutableListOf<Any>()
    private val tags = PlayedTags()

    private fun show(options: TransactionOptions = this.options, language: String = "en", hide: Boolean = false, format: NumberFormat = NumberFormat.DOT_COMMA, form: TransactionForm = this.form, startTyping: Boolean = true) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(format, hide, "COP", language), LocalRates provides rates) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    NewTransactionScreen(form, options, onSave = { saves++ }, onNewAccount = { newAccount++ }, tags = tags, onCreatePerson = { created += it }, startTyping = startTyping,
                        exchange = form.conversion(options)?.let { (from, to) -> rates.exchange(from, to) })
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
        compose.onNodeWithTag("pick-c2").assertDoesNotExist()
        tap("pick-c1")
        compose.onNodeWithText("Food › Lunch").assertExists()
        // DEC-224: the keypad left with the first choice, and saving stays at hand.
        compose.onNodeWithTag("key-save").assertDoesNotExist()
        tap("save-transaction")
        assertEquals(1, saves)
        assertEquals("a1", form.accountId)
        assertEquals("c1", form.categoryId)
    }

    @Test
    fun `AC-XCT-001-04 the keypad and the result follow the user's number format`() {
        show()
        "1500,50+0,50".forEach { tap("key-${if (it == '+') "+" else it.toString()}") }
        compose.onNodeWithText("1.500,50+0,50").assertExists()
        compose.onNodeWithText("= 1.501,00").assertExists()
    }

    @Test
    fun `BR-XCT-002 with the comma-dot format the keypad offers the point and groups with commas`() {
        val other = TransactionForm(NumberFormat.COMMA_DOT)
        show(format = NumberFormat.COMMA_DOT, form = other)
        compose.onNodeWithTag("key-,").assertDoesNotExist()
        "1500.50+0.50".forEach { tap("key-$it") }
        compose.onNodeWithText("1,500.50+0.50").assertExists()
        compose.onNodeWithText("= 1,501.00").assertExists()
    }

    @Test
    fun `AC-SET-003-02 with hidden amounts the digits being typed are visible`() {
        show(hide = true)
        listOf("4", "5", "6").forEach { tap("key-$it") }
        compose.onNodeWithText("456").assertExists()
    }

    @Test
    fun `UI-TRX-004 a transfer offers from and to, and between currencies says what arrives and at which rate`() {
        show()
        "4000".forEach { tap("key-$it") }
        tap("type-transfer")
        tap("choose-account")
        tap("account-a1")
        tap("choose-to-account")
        compose.onNodeWithTag("to-account-a1").assertDoesNotExist()
        compose.onNodeWithTag("amount-converted").assertDoesNotExist()
        tap("to-account-a2")
        compose.onNodeWithText("1,00 USD arrive").assertExists()
        compose.onNodeWithText("1 USD = 4.000,00 COP", substring = true).assertExists()
        assertEquals(TransactionType.TRANSFER, form.type)
    }

    @Test
    fun `AC-CUR-006-04 an amount in the currency of a foreign account also says what it is worth in the local one`() {
        show(form = form.apply { accountId = "a2" })
        "100".forEach { tap("key-$it") }
        compose.onNodeWithTag("local-worth", useUnmergedTree = true).assertTextEquals("≈ 400.000,00 COP")
    }

    @Test
    fun `UI-TRX-005 note, tags, payee, method and warranty are in the same form`() {
        show()
        compose.onNodeWithTag("note").performTextInput("Lunch with Ana")
        tap("add-tag")
        tap("tags-t1")
        compose.onNodeWithTag("chosen-tag-t1").assertExists()
        // DEC-178: without an account that sets it, cash and bank transfer are offered.
        compose.onNodeWithTag("method-${PaymentMethod.DEBIT_CARD.code}").assertDoesNotExist()
        tap("method-${PaymentMethod.CASH.code}")
        // UI-WAR-001: the warranty window, with its months and product, accepted with OK.
        tap("warranty-row")
tap("warranty-quick-24")
        compose.onNodeWithTag("warranty-product", useUnmergedTree = true).performTextInput("Phone")
        tap("warranty-accept")
        assertEquals("Lunch with Ana", form.note)
        assertEquals(listOf("t1"), form.tagIds.toList())
        assertEquals(PaymentMethod.CASH, form.method)
        assertEquals("24", form.warrantyMonths)
        assertEquals("Phone", form.warrantyProduct)
        compose.onNodeWithText("24 months · Phone").assertExists()
        // "No warranty" clears both.
        tap("warranty-row")
        tap("warranty-none")
        assertEquals("", form.warrantyMonths)
        assertEquals("", form.warrantyProduct)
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

    @Test
    fun `UI-CAT-001 the picker shows the most frequent, then categories that open their subcategories, and searches`() {
        show(options.copy(
            categories = listOf(
                CategoryOption("p", "Food", TransactionType.EXPENSE, "cat_food_food_drinks", null, "Food"),
                CategoryOption("ch", "Food › Lunch", TransactionType.EXPENSE, "cat_food_restaurant", "p", "Lunch"),
                CategoryOption("x", "Home", TransactionType.EXPENSE, "cat_home_house", null, "Home"),
            ),
            frequent = mapOf(TransactionType.EXPENSE to listOf("ch")),
        ))
        tap("choose-category")
        compose.onNodeWithTag("frequent-ch").assertExists()
        compose.onNodeWithTag("pick-ch").assertDoesNotExist()
        tap("pick-p")
        compose.onNodeWithTag("pick-ch").assertExists()
        tap("category-picker-back")
        compose.onNodeWithTag("category-search").performTextInput("lun")
        compose.onNodeWithTag("pick-x").assertDoesNotExist()
        tap("pick-ch")
        assertEquals("ch", form.categoryId)
    }

    @Test
    fun `UI-TAG-001 BR-TRX-006 after the third tag "Add tag" leaves, and a tag is removed after confirming`() {
        form.tagIds.addAll(listOf("t1", "t2", "t3"))
        show(options.copy(tags = listOf(NamedOption("t1", "Trip", "#e91e63"), NamedOption("t2", "Work"), NamedOption("t3", "Kids"))))
        compose.onNodeWithTag("add-tag").assertDoesNotExist()
        tap("remove-tag-t2")
        tap("confirm-yes")
        assertEquals(listOf("t1", "t3"), form.tagIds.toList())
        compose.onNodeWithTag("add-tag").assertExists()
    }

    @Test
    fun `UI-CPT-001 a payee can be registered from the transaction`() {
        show()
        tap("choose-person")
        tap("person-new")
        compose.onNodeWithTag("person-first").performTextInput("Luis")
        compose.onNodeWithTag("person-last").performTextInput("Pérez")
        tap("person-sheet-save")
        assertEquals(listOf<Any>(com.yourfinanceapp.app.ui.catalog.PersonDraft(null, "Luis", "Pérez")), created)
    }

    @Test
    fun `UI-TAG-001 a tag created from the transaction is chosen without leaving the form`() {
        show()
        tap("add-tag")
        tap("tags-new")
        compose.onNodeWithTag("tag-name").performTextInput("Gifts")
        tap("tag-sheet-save")
        tap("confirm-yes")
        assertEquals("Gifts", tags.created.single().name)
        assertEquals(listOf("new-1"), form.tagIds.toList())
        compose.onNodeWithTag("details").assertExists()
    }

    @Test
    fun `UI-TRX-005 the keypad leaves while something else is filled in and comes back with the amount`() {
        show()
        compose.onNodeWithTag("key-7").assertExists()
        tap("choose-category")
        tap("pick-c1")
        compose.onNodeWithTag("key-7").assertDoesNotExist()
        // Saving is always at hand.
        tap("save-transaction")
        assertEquals(1, saves)
        tap("amount")
        compose.onNodeWithTag("save-transaction").assertDoesNotExist()
        tap("key-7")
        assertEquals("7", form.amount)
        compose.onNodeWithTag("note").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithTag("key-7").assertDoesNotExist()
    }

    @Test
    fun `UI-TRX-005 the gross amount of an income is typed on the same keypad`() {
        form.choose(TransactionType.INCOME)
        show(startTyping = false)
        compose.onNodeWithTag("key-7").assertDoesNotExist()
        tap("gross")
        "90".forEach { tap("key-$it") }
        assertEquals("90", form.gross)
        assertEquals("", form.amount)
    }
}
