package com.yourfinanceapp.app.ui.transactions

import androidx.compose.ui.test.assertIsOff
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.Amortization
import com.yourfinanceapp.rules.interest.PlanTerms
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardCycle
import androidx.compose.ui.test.onAllNodesWithTag
import com.yourfinanceapp.rules.account.CardCharging
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.support.PlayedCards
import com.yourfinanceapp.app.support.PlayedPeople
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
import java.math.BigDecimal
import java.time.LocalDate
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
    /** The accounts asked for, with whether each was the one that receives. */
    private val newAccounts = mutableListOf<Boolean>()

    private val rates = PlayedRates("COP" to "4000")
    private val people = PlayedPeople()
    private val tags = PlayedTags()
    private val cards = PlayedCards()

    private fun show(options: TransactionOptions = this.options, language: String = "en", hide: Boolean = false, format: NumberFormat = NumberFormat.DOT_COMMA, form: TransactionForm = this.form, startTyping: Boolean = true, today: LocalDate = LocalDate.of(2026, 12, 10)) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(format, hide, "COP", language), LocalRates provides rates) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    NewTransactionScreen(form, options, onSave = { saves++ }, onNewAccount = { newAccounts += it }, tags = tags, people = people, cards = cards, startTyping = startTyping, today = today,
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
        compose.onNodeWithText("1 USD = 4.000 COP", substring = true).assertExists()
        assertEquals(TransactionType.TRANSFER, form.type)
    }

    @Test
    fun `AC-CUR-006-04 an amount in the currency of a foreign account also says what it is worth in the local one`() {
        show(form = form.apply { accountId = "a2" })
        "100".forEach { tap("key-$it") }
        compose.onNodeWithTag("local-worth", useUnmergedTree = true).assertTextEquals("≈ 400.000 COP")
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
        tap("warranty-more")
        tap("warranty-less")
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
        show(TransactionOptions(loaded = true))
        tap("choose-account")
        assertEquals(listOf(false), newAccounts)
    }

    @Test
    fun `FR-TRX-003 with a single account a transfer says that another one is missing and offers to create it`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "a1").apply { choose(TransactionType.TRANSFER) }
        show(options.copy(accounts = options.accounts.take(1)), form = form)
        tap("choose-to-account")
        compose.onNodeWithTag("to-account-empty").assertTextEquals("You have no other account to choose. Create one to go on")
        tap("account-new")
        assertEquals(listOf(true), newAccounts)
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
    fun `UI-CAT-001 the phone's back leaves the subcategories first, and then the picker`() {
        show(options.copy(categories = listOf(
            CategoryOption("p", "Food", TransactionType.EXPENSE, "cat_food_food_drinks", null, "Food"),
            CategoryOption("ch", "Food › Lunch", TransactionType.EXPENSE, "cat_food_restaurant", "p", "Lunch"),
            CategoryOption("x", "Home", TransactionType.EXPENSE, "cat_home_house", null, "Home"),
        )))
        fun back() { compose.runOnUiThread { @Suppress("DEPRECATION") org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }; compose.waitForIdle() }
        tap("choose-category")
        tap("pick-p")
        compose.onNodeWithTag("pick-ch").assertExists()
        back()
        compose.onNodeWithTag("pick-ch").assertDoesNotExist()
        compose.onNodeWithTag("pick-x").assertExists()
        back()
        compose.onNodeWithTag("category-picker").assertDoesNotExist()
        assertEquals(null, form.categoryId)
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
        // The sheet stays under the question until the person exists.
        compose.onNodeWithTag("person-first").assertExists()
        tap("contact-save")
        assertEquals(listOf(com.yourfinanceapp.app.ui.catalog.PersonDraft(null, "Luis", "Pérez") to true), people.created)
        assertEquals("person-1", form.personId)
        compose.onNodeWithTag("person-first").assertDoesNotExist()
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

    /** "Visa" with a limit of 2,000,000.00 at 2 % monthly, 3 % for cash advances, and 300,000.00 owed on it. */
    private val visa = AccountOption("v", "Visa", AccountType.CREDIT_CARD, "COP", "#000000", -300_000_00, creditLimitMinor = 2_000_000_00, purchaseRate = BigDecimal("0.02"), advanceRate = BigDecimal("0.03"))
    private val withCard = options.copy(accounts = options.accounts + visa)

    private fun line(tag: String) = compose.onNodeWithTag(tag).onChildren().fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString("") }

    @Test
    fun `AC-TRX-029-03 a cash advance says what it is and shows its installments before it is recorded`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { choose(TransactionType.TRANSFER); toAccountId = "a1" }
        show(withCard, form = form, startTyping = false)
        compose.onNodeWithTag("advance-hint").assertExists()
        compose.onNodeWithTag("purchase-interest").assertDoesNotExist()
        // AC-TRX-029-05: in one installment, a month of interest.
        "500000".forEach { form.key("$it") }
        compose.waitForIdle()
        assertEquals(listOf("Paid on Jan 10, 2027", "515.000 COP"), line("installments-only"))
        assertEquals(listOf("Interest in total", "15.000 COP"), line("installments-interest"))
        // The amount, 500,000.00, in 2 installments at the rate of the advances.
        tap("installments-more")
        assertEquals(listOf("Every month from Jan 10, 2027", "261.305,42 COP"), line("installments-first"))
        assertEquals(listOf("Last, Feb 10, 2027", "261.305,42 COP"), line("installments-last"))
        assertEquals(listOf("Interest in total", "22.610,84 COP"), line("installments-interest"))
        compose.onNodeWithTag("installments-why").assertTextEquals("You pay the same every month, and each time less of it is interest")
        compose.onNodeWithTag("installments-only").assertDoesNotExist()
        tap("installments-12")
        compose.onNodeWithTag("installments").assertTextEquals("12")
        tap("installments-less")
        assertEquals(11, form.installments)
    }

    @Test
    fun `DEC-230 a card purchase uses the rate of the purchases, and without a rate says what is missing`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { installments = 2 }
        var options by mutableStateOf(withCard)
        compose.setContent {
            Localized("en") {
                CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "en"), LocalRates provides rates) {
                    AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                        NewTransactionScreen(form, options, onSave = {}, onNewAccount = {}, tags = tags, people = people, cards = cards, startTyping = false, today = LocalDate.of(2026, 12, 10))
                    }
                }
            }
        }
        // Without an amount there is nothing to divide yet.
        compose.onNodeWithTag("installments-first").assertDoesNotExist()
        compose.onNodeWithTag("installments-no-rate").assertDoesNotExist()
        "500000".forEach { form.key("$it") }
        compose.waitForIdle()
        assertEquals(listOf("Every month from Jan 10, 2027", "257.524,75 COP"), line("installments-first"))
        assertEquals(listOf("Interest in total", "15.049,51 COP"), line("installments-interest"))
        compose.onNodeWithTag("advance-hint").assertDoesNotExist()
        // AC-TRX-032-01: the shop offers them without interest.
        tap("purchase-interest")
        assertEquals(listOf("Interest in total", "0 COP"), line("installments-interest"))
        compose.onNodeWithTag("installments-why").assertDoesNotExist()
        assertEquals(true, (form.input(options) as com.yourfinanceapp.rules.RuleResult.Ok).value.interestFree)
        tap("purchase-interest")
        options = options.copy(accounts = options.accounts.map { if (it.id == "v") it.copy(purchaseRate = null) else it })
        compose.waitForIdle()
        compose.onNodeWithTag("installments-no-rate").assertExists()
        compose.onNodeWithTag("installments-first").assertDoesNotExist()
        // A purchase in one installment has none, unless the card charges it (AC-TRX-032-03).
        tap("installments-1")
        compose.onNodeWithTag("installments-no-rate").assertDoesNotExist()
        compose.onNodeWithTag("installments-only").assertDoesNotExist()
        options = withCard
        tap("purchase-interest")
        assertEquals(listOf("Paid on Jan 10, 2027", "510.000 COP"), line("installments-only"))
        assertEquals(true, (form.input(options) as com.yourfinanceapp.rules.RuleResult.Ok).value.interestInOne)
        tap("purchase-interest")
        compose.onNodeWithTag("installments-only").assertDoesNotExist()
        // Another account has no installments.
        tap("pay-with-account")
        tap("account-a1")
        compose.onNodeWithTag("installments-card").assertDoesNotExist()
    }

    // ---- how the next payments change (FR-ACC-037) ----

    private val december = LocalDate.of(2026, 12, 20)

    /** "Visa", cut on day 15 and paid on day 5, with a laptop of 12 installments of 50,000.00, of which 2 are paid. */
    private fun withDebt(laptop: Boolean = true, cycle: CardCycle? = CardCycle(15, 5)): TransactionOptions {
        val plan = Amortization.card(528_767_06, 12, PlanTerms(BigDecimal("0.02")), LocalDate.of(2026, 10, 10), cycle)
        val book = CardBook(0, today = december, cycle = cycle).let { if (laptop) it + CardCharge("laptop", 12, plan.drop(2), plan.take(2)) else it }
        return options.copy(accounts = options.accounts + visa.copy(balanceMinor = book.balanceMinor, advanceRate = BigDecimal("0.025"), cycle = cycle, book = book))
    }

    private fun payments(): List<String?> = listOf("payment-first", "payment-after").map { tag ->
        compose.waitForIdle()
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("")
    }

    private fun typed(amount: String) = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { amount.forEach { key("$it") } }

    @Test
    fun `AC-ACC-037-01 AC-ACC-037-02 a purchase in one installment raises one payment, that of its statement`() {
        val form = typed("100000").apply { happenedOn(LocalDate.of(2026, 12, 14), december) }
        show(withDebt(), form = form, startTyping = false, today = december)
        assertEquals(listOf("Your payment of Jan 5, 2027 goes from 50.000 COP to 150.000 COP", "The one after it goes back to 50.000 COP"), payments())
        form.happenedOn(december, december)
        assertEquals(listOf("Your payment of Jan 5, 2027 stays at 50.000 COP", "The one after it goes from 50.000 COP to 150.000 COP"), payments())
        // Without an amount there is nothing to say.
        repeat(6) { form.key(TransactionForm.DELETE) }
        assertEquals(listOf(null, null), payments())
    }

    @Test
    fun `AC-ACC-037-03 a purchase in several installments raises both payments, more when it has interest`() {
        val form = typed("100000").apply { happenedOn(LocalDate.of(2026, 12, 14), december); installments = 4 }
        show(withDebt(), form = form, startTyping = false, today = december)
        assertEquals(listOf("Your payment of Jan 5, 2027 goes from 50.000 COP to 76.262,38 COP", "The one after it will be 76.262,38 COP"), payments())
        tap("purchase-interest")
        assertEquals(listOf("Your payment of Jan 5, 2027 goes from 50.000 COP to 75.000 COP", "The one after it will be 75.000 COP"), payments())
    }

    @Test
    fun `AC-ACC-037-04 a card with nothing to pay says what its first payment will be`() {
        val form = typed("100000").apply { happenedOn(LocalDate.of(2026, 12, 14), december) }
        var options by mutableStateOf(withDebt(laptop = false))
        compose.setContent {
            Localized("en") {
                CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "en"), LocalRates provides rates) {
                    AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                        NewTransactionScreen(form, options, onSave = {}, onNewAccount = {}, tags = tags, people = people, cards = cards, startTyping = false, today = december)
                    }
                }
            }
        }
        assertEquals(listOf("Your payment of Jan 5, 2027 will be 100.000 COP", null), payments())
        // Without the days of the card nothing says when.
        options = withDebt(laptop = false, cycle = null)
        assertEquals(listOf("Your next payment will be 100.000 COP", null), payments())
        // A card whose rate is missing cannot say what its installments will be.
        options = withDebt().let { o -> o.copy(accounts = o.accounts.map { if (it.id == "v") it.copy(purchaseRate = null) else it }) }
        form.installments = 4
        assertEquals(listOf(null, null), payments())
    }

    @Test
    fun `BR-ACC-038 a cash advance with its cost, and with hidden amounts no figure`() {
        val form = typed("100000").apply { choose(TransactionType.TRANSFER); toAccountId = "a1"; happenedOn(LocalDate.of(2026, 12, 14), december); installments = 36; transferCost = "5000" }
        show(withDebt(), form = form, startTyping = false, today = december)
        assertEquals(listOf("Your payment of Jan 5, 2027 goes from 50.000 COP to 59.245,16 COP", "The one after it goes from 50.000 COP to 54.245,16 COP"), payments())
    }

    private fun charged(charging: CardCharging) = withCard.copy(accounts = withCard.accounts.map { if (it.id == "v") it.copy(charging = charging) else it })

    @Test
    fun `AC-ACC-014-12 when the first payment has no interest, the second one that brings it is shown apart`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { installments = 6 }
        show(charged(CardCharging(firstInterestFree = true)), form = form, startTyping = false)
        "600000".forEach { form.key("$it") }
        compose.waitForIdle()
        assertEquals(listOf("First, Jan 10, 2027", "95.115,49 COP"), line("installments-first"))
        assertEquals(listOf("Second, Feb 10, 2027", "119.115,49 COP"), line("installments-second"))
        assertEquals(listOf("The others, until Jun 10, 2027", "107.115,49 COP"), line("installments-last"))
        assertEquals(listOf("Interest in total", "42.692,91 COP"), line("installments-interest"))
        compose.onNodeWithTag("installments-why").assertTextEquals("The first one has no interest: that of its month comes with the second one")
        // With fewer there is nothing between them.
        form.installments = 3
        compose.waitForIdle()
        assertEquals("Last, Mar 10, 2027", line("installments-last").first())
        form.installments = 2
        compose.waitForIdle()
        compose.onNodeWithTag("installments-second").assertDoesNotExist()
        assertEquals("Last, Feb 10, 2027", line("installments-last").first())
    }

    @Test
    fun `BR-ACC-013 in a long plan the last installment only differs by what it rounds`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { installments = 60 }
        show(withCard, form = form, startTyping = false)
        "150000".forEach { form.key("$it") }
        compose.waitForIdle()
        // 62 cents more in the last one, of what the other 59 rounded.
        assertEquals(listOf("Every month from Jan 10, 2027", "4.315,19 COP"), line("installments-first"))
        assertEquals("4.315,81 COP", line("installments-last").last())
        compose.onNodeWithTag("installments-second").assertDoesNotExist()
        compose.onNodeWithTag("installments-why").assertTextEquals("You pay the same every month, and each time less of it is interest")
    }

    @Test
    fun `AC-ACC-014-01 installments that go down show the first and the last`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { installments = 3 }
        show(charged(CardCharging(PlanMethod.CONSTANT_PRINCIPAL)), language = "es", form = form, startTyping = false)
        "1200000".forEach { form.key("$it") }
        compose.waitForIdle()
        assertEquals(listOf("424.000 COP", "408.000 COP"), listOf("first", "last").map { line("installments-$it").last() })
        assertEquals("Primera, ", line("installments-first").first().take(9))
        compose.onNodeWithTag("installments-why").assertTextEquals("Cada una es un poco menor que la anterior: los intereses se cobran solo sobre lo que aún debes")
    }

    @Test
    fun `AC-ACC-033-01 AC-ACC-033-02 a cash advance starts with the installments of the card, and another number can be kept`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { choose(TransactionType.TRANSFER); toAccountId = "a1" }
        show(charged(CardCharging(advanceInstallments = 36)), form = form, startTyping = false)
        compose.onNodeWithTag("installments").assertTextEquals("36")
        compose.onNodeWithTag("installments-always").assertDoesNotExist()
        tap("installments-60")
        compose.onNodeWithTag("installments").assertTextEquals("60")
        compose.onNodeWithTag("installments-more").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(60, form.installments)
        compose.onNodeWithTag("installments-always", useUnmergedTree = false).assertIsOff()
        compose.onNodeWithText("Your next cash advances will start with 60 installments", useUnmergedTree = true).assertExists()
        tap("installments-always")
        assertEquals(true, form.always)
        tap("installments-36")
        compose.onNodeWithTag("installments-always").assertDoesNotExist()
    }

    @Test
    fun `AC-ACC-033-02 what is kept says what it is, in Spanish too`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v")
        show(withCard, language = "es", form = form, startTyping = false)
        tap("purchase-interest")
        compose.onNodeWithText("Tus próximas compras a una cuota saldrán con intereses", useUnmergedTree = true).assertExists()
        tap("purchase-interest")
        compose.onNodeWithTag("installments-always").assertDoesNotExist()
        form.typedIn = "USD"
        tap("installments-24")
        compose.onNodeWithText("Tus próximas compras en otra moneda saldrán a 24 cuotas", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `DEC-236 a transfer that pays a card or a loan says it is no expense, and any other transfer says nothing`() {
        val debts = options.copy(accounts = options.accounts + listOf(
            AccountOption("v1", "Visa", AccountType.CREDIT_CARD, "COP", "#2e7d32", -60_000_000, creditLimitMinor = 200_000_000),
            AccountOption("l1", "Car", AccountType.LOAN, "COP", "#2e7d32", -800_000_000),
        ))
        form.choose(TransactionType.TRANSFER, debts)
        form.accountId = "a1"
        form.toAccountId = "v1"
        show(debts)
        compose.onNodeWithTag("pays-debt").assertTextEquals("This pays what you owe: it is not a new expense")
        form.toAccountId = "l1"
        compose.waitForIdle()
        compose.onNodeWithTag("pays-debt").assertExists()
        form.toAccountId = "a2"
        compose.waitForIdle()
        compose.onNodeWithTag("pays-debt").assertDoesNotExist()
        // Out of the card it is a cash advance, with its own explanation.
        form.accountId = "v1"
        form.toAccountId = "a1"
        compose.waitForIdle()
        compose.onNodeWithTag("pays-debt").assertDoesNotExist()
        compose.onNodeWithTag("advance-hint").assertExists()
    }

    @Test
    fun `DEC-236 an expense of interest says that paying the debt itself is a transfer`() {
        val interest = options.copy(categories = options.categories + CategoryOption("c9", "Financial expenses › Loans, interest", TransactionType.EXPENSE, "cat_finance_loan_interest", interest = true))
        form.categoryId = "c1"
        show(interest, startTyping = false)
        compose.onNodeWithTag("only-interest").assertDoesNotExist()
        form.categoryId = "c9"
        compose.waitForIdle()
        compose.onNodeWithTag("only-interest").assertTextEquals("Only interest goes here. To pay the debt itself, record a transfer to the card or loan")
    }

    @Test
    fun `DEC-230 the method of a cash advance is proposed from where the money arrives, until another is picked`() {
        val savings = AccountOption("a3", "Savings", AccountType.SAVINGS, "COP", "#1565c0", 0)
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { choose(TransactionType.TRANSFER); toAccountId = "a1" }
        show(withCard.copy(accounts = withCard.accounts + savings), form = form, startTyping = false)
        assertEquals(PaymentMethod.CASH, form.method)
        form.toAccountId = "a3"
        compose.waitForIdle()
        assertEquals(PaymentMethod.BANK_TRANSFER, form.method)
        tap("method-cash")
        form.toAccountId = "a2"
        compose.waitForIdle()
        assertEquals(PaymentMethod.CASH, form.method)
        // Any other transfer from an account that leaves the choice to the user has nothing proposed.
        form.accountId = "a3"; form.method = null
        compose.waitForIdle()
        assertEquals(null, form.method)
    }

    @Test
    fun `DEC-230 a card says what can still be taken from it, and what is owed when it receives money`() {
        val form = TransactionForm(NumberFormat.DOT_COMMA, "v").apply { choose(TransactionType.TRANSFER); toAccountId = "a1" }
        show(withCard, form = form, startTyping = false)
        compose.onNodeWithText("From the card").assertExists()
        compose.onNodeWithText("Available credit: 1.700.000 COP").assertExists()
        form.accountId = "a1"; form.toAccountId = "v"
        compose.waitForIdle()
        compose.onNodeWithText("From account").assertExists()
        compose.onNodeWithText("You owe on it: 300.000 COP").assertExists()
        compose.onNodeWithTag("installments-card").assertDoesNotExist()
    }

    @Test
    fun `DEC-241 a transfer that takes more than what is outside installments leads to paying them ahead`() {
        // Of 600,000.00 owed, 400,000.00 go by installments.
        val debts = options.copy(accounts = options.accounts + AccountOption("v1", "Visa", AccountType.CREDIT_CARD, "COP", "#2e7d32", -60_000_000,
            creditLimitMinor = 200_000_000, inInstallmentsMinor = 40_000_000))
        form.choose(TransactionType.TRANSFER, debts)
        form.accountId = "a1"
        form.toAccountId = "v1"
        show(debts)
        form.propose(20_000_000)
        compose.waitForIdle()
        compose.onNodeWithTag("pays-debt").assertExists()
        form.propose(20_000_100)
        compose.waitForIdle()
        compose.onNodeWithTag("pays-debt").assertDoesNotExist()
        compose.onNodeWithTag("pays-installments").assertExists()
    }

    @Test
    fun `BR-TRX-030 it was today unless the user says yesterday or another day`() {
        show()
        compose.onNodeWithTag("when-2026-12-10").assertExists()
        assertEquals(null, form.occurredOn)
        tap("when-2026-12-09")
        assertEquals(LocalDate.of(2026, 12, 9), form.occurredOn)
        tap("when-2026-12-10")
        assertEquals(null, form.occurredOn)
        tap("when-other")
        compose.onNodeWithTag("day-save").assertExists()
        tap("day-save")
        compose.onNodeWithTag("day-save").assertDoesNotExist()
        assertEquals(null, form.occurredOn)
        // A day chosen further back is written in place of "Another day".
        compose.runOnIdle { form.happenedOn(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)) }
        compose.onNodeWithTag("when-other").assertExists()
        compose.onNodeWithText("Another day").assertDoesNotExist()
    }
}
