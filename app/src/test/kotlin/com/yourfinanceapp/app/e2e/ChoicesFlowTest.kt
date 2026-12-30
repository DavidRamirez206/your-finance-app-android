package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.rules.home.CardKind
import com.yourfinanceapp.rules.settings.DarkIconColors
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.settings.AppearanceMode
import com.yourfinanceapp.rules.settings.Theme
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.time.PeriodOption
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a person chooses about the app follows them to their other phone. */
@RunWith(RobolectricTestRunner::class)
class ChoicesFlowTest : MirroredTest() {
    @Test
    fun `the home, its accounts and its periods`(): Unit = runBlocking {
        val ids = listOf("Nequi", "Bank", "Cash").map { open(it, 100_000_00) }; mirrored("accounts")
        val shown = ana.home.view().cards
        for (kind in shown) { ok(ana.home.remove(kind)); mirrored("without $kind") }
        for (kind in CardKind.entries) { ok(ana.home.add(kind)) }; mirrored("every card")
        ok(ana.home.move(CardKind.entries.last(), 0)); ok(ana.home.move(CardKind.entries.first(), 5)); mirrored("moved")
        for (kind in CardKind.entries) for (period in PeriodOption.entries) ana.home.setPeriod(kind, period)
        mirrored("every period a card takes", except = setOf("periods"))
        ana.home.shownAccounts().drop(1).forEach { ok(ana.home.deselectAccount(it.id)) }; mirrored("one account")
        ids.forEach { ana.home.selectAccount(it) }; mirrored("all of them")
        assertEquals(ana.home.view(), tablet.home.view())
        for (kind in CardKind.entries) assertEquals(ana.home.period(kind), tablet.home.period(kind))
        assertEquals(ana.home.shownAccounts().map { it.id }, tablet.home.shownAccounts().map { it.id })
    }

    @Test
    fun `how the app looks and what it hides`(): Unit = runBlocking {
        // The names of the default categories are of the language of each phone.
        ana.settings.setLanguage("es"); mirrored("Spanish", except = setOf("nameKey")); ana.settings.setLanguage("en"); mirrored("English", except = setOf("nameKey"))
        AppearanceMode.entries.forEach { ana.settings.setAppearanceMode(it) }; mirrored("mode", except = setOf("nameKey"))
        Theme.entries.forEach { ana.settings.setTheme(it) }; mirrored("theme", except = setOf("nameKey"))
        DarkIconColors.entries.forEach { ana.settings.setDarkIconColors(it) }; NumberFormat.entries.forEach { ana.settings.setNumberFormat(it) }; mirrored("icons and numbers", except = setOf("nameKey"))
        ana.settings.setWhiteText(true); ana.settings.setSounds(false); ana.settings.setHideAmounts(true); ana.settings.setEmailOptOut(true); mirrored("switches", except = setOf("nameKey"))
        for (day in listOf(1, 15, 28)) { ok(ana.settings.setMonthStartDay(day)); mirrored("month from $day", except = setOf("nameKey")) }
        ok(ana.settings.setSmallExpenseLimit(20_000_00, "COP")); mirrored("small expenses", except = setOf("nameKey")); ok(ana.settings.setSmallExpenseLimit(null, "COP")); mirrored("without them", except = setOf("nameKey"))
        assertEquals(ana.settings.current(), tablet.settings.current())
    }

    @Test
    fun `categories hidden and shown, notices and warranties`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        val kinds = ana.db.ledger().categories().filter { it.type == "expense" && it.parentId == null }.take(3)
        for (kind in kinds) ok(ana.categories.setVisibility(kind.id, false)); mirrored("hidden")
        ok(ana.categories.setVisibility(kinds.first().id, true)); mirrored("shown again")
        ana.readNotices()
        val types = ana.notices.preferences().first()
        assertTrue(types.isNotEmpty())
        for (type in types) ok(ana.notices.setEnabled(type.type, !type.enabled))
        types.forEach { ana.notices.setReminderTime(it.type, java.time.LocalTime.of(7, 0)) }
        ok(ana.notices.setWarrantyReminders(listOf(30, 7, 1)))
        ana.sync(); val chosen = ana.notices.preferences().first(); ana.readNotices(); tablet.readNotices()
        assertEquals(chosen, ana.notices.preferences().first()); assertEquals(chosen, tablet.notices.preferences().first())
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 200_000_00) { it.copy(warrantyMonths = 12, warrantyProduct = "Phone") })); mirrored("a warranty")
        assertEquals(listOf("Phone"), tablet.warranties.list().map { it.product })
        ana.notices.markAllRead(); ana.notices.clear(); mirrored("no notices")
    }

    @Test
    fun `a list becomes a purchase, and is prepared again`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        val market = ok(ana.shopping.create("Market", "Weekly", "COP", listOf(ItemInput("Milk", 4_000_00), ItemInput("Rice", 5_000_00)))); mirrored("a list")
        ok(ana.shopping.checkAll(market, true)); mirrored("all bought")
        val items = ana.shopping.observeItems(market).first().map { it.id }
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 9_000_00))); ok(ana.shopping.markRecorded(market, items)); mirrored("recorded")
        ok(ana.shopping.markRecorded(market, items.take(1), recorded = false)); ok(ana.shopping.updateItem(items.first(), "Oat milk", 6_000_00, 2)); mirrored("one again")
        ok(ana.shopping.update(market, "Groceries", null, "COP")); ok(ana.shopping.checkAll(market, false)); mirrored("renamed")
    }

    @Test
    fun `the local currency changes, and one in use is not removed`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00)
        assertEquals<Any>(CurrencyChange.Done, ana.currencies.add("USD")); assertEquals<Any>(CurrencyChange.Done, ana.currencies.add("EUR"))
        val dollars = ok(ana.accounts.create(AccountInput(name = "Dollars", description = "", type = AccountType.SAVINGS, currency = "USD", color = "#2E7D32", initialBalanceMinor = 500_00)))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 40_000_00) { it.copy(original = OriginalAmount(10_00, "USD")) }))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, dollars, 3_00))); mirrored("dollars")
        assertEquals<Any>(CurrencyChange.Refused("BR-CUR-004", "account", "Dollars"), ana.currencies.remove("USD"))
        assertEquals<Any>(CurrencyChange.Done, ana.currencies.remove("EUR"))
        assertEquals<Any>(CurrencyChange.Done, ana.currencies.makeLocal("USD"))
        ana.sync(); tablet.sync(); compare("in dollars", ana.holds(), tablet.holds())
        // BR-TRX-027: worth exactly what was typed in the currency that is now the local one.
        val typed = ana.db.home().latest(10).single { it.originalCurrency == "USD" }
        assertEquals(10_00L, typed.localRate!!.toBigDecimal().multiply(typed.amountMinor.toBigDecimal()).setScale(0, java.math.RoundingMode.HALF_UP).toLong())
        assertEquals<Any>(CurrencyChange.Refused("BR-CUR-004", "local_currency"), ana.currencies.remove("USD"))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, nequi, 4_000_00))); mirrored("spent after it")
        assertEquals<Any>(CurrencyChange.Done, ana.currencies.makeLocal("COP"))
        ana.sync(); tablet.sync(); compare("in pesos again", ana.holds(), tablet.holds())
    }
}
