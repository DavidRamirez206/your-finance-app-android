package com.yourfinanceapp.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.MainActivity
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Openings
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.StatisticsSection
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.schemeOf
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import androidx.compose.ui.graphics.toArgb
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** The widgets as the phone draws them, from the data of the device (FR-HOM-015). */
class MoneyWidgetsTest : SharedThingsTest() {
    private class Memory : SecretStore {
        val values = mutableMapOf<String, ByteArray>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: ByteArray) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val lock = DeviceLock(Memory(), { false })
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val budgets by lazy { BudgetUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), source) }
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), online) }
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions, online) }
    private val widgets by lazy { MoneyWidgets(context, db, StatisticsUseCases(source), budgets, goals, planned, lock) { sessionEnded } }
    private var sessionEnded = false

    private fun drawn(views: RemoteViews): View = views.apply(context, FrameLayout(context))
    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.visible(id: Int) = findViewById<View>(id).visibility == View.VISIBLE
    private fun shown(kind: WidgetKind, id: Int = 0, size: WidgetSize = WidgetSize()) = runBlocking { drawn(widgets.draw(kind, widgets.scene(), id, size)) }
    private fun summary() = shown(WidgetKind.SUMMARY)

    /** Touches a button that the widget answers by itself: the phone sends it to the class of that widget. */
    private suspend fun touch(kind: WidgetKind, button: Int, id: Int = 0) {
        val sent = shadowOf(context as android.app.Application)
        val before = sent.broadcastIntents.size
        shown(kind, id).findViewById<View>(button).performClick()
        val intent = sent.broadcastIntents.drop(before).single()
        assertEquals(kind.provider.name, intent.component?.className)
        widgets.touched(kind, intent)
    }

    /** Touches [id] and gives what the app is asked to open. */
    private fun Activity.opened(view: View, id: Int): Intent {
        view.findViewById<View>(id).performClick()
        return assertNotNull(shadowOf(context as android.app.Application).nextStartedActivity).also { assertEquals(MainActivity::class.java.name, it.component?.className) }
    }

    /** A widget as the phone knows it once the user placed it. */
    private fun info(widget: Class<*>) = AppWidgetProviderInfo().apply {
        provider = ComponentName(context, widget)
        ReflectionHelpers.setField(this, "providerInfo", ActivityInfo().apply { applicationInfo = context.applicationInfo })
    }

    private suspend fun month() {
        me()
        val wallet = account("Wallet", balance = 100_000_000)
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 50_000_000, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH)))
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 80_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
    }

    private suspend fun prefer(change: PreferencesEntity.() -> PreferencesEntity) = db.preferences().upsert((db.preferences().get() ?: PreferencesEntity()).change())

    @Test
    fun `AC-HOM-015-01 the money, the month, the language and the theme of the app`() = runBlocking {
        month()
        prefer { copy(language = "es", numberFormat = "dot_comma", theme = "feminine", appearanceMode = "dark") }
        val shown = summary()
        assertEquals(listOf("700.000 COP", "500.000 COP", "800.000 COP"), listOf(R.id.widget_available, R.id.widget_income, R.id.widget_expenses).map { shown.text(it) })
        assertEquals(listOf("Dinero disponible", "Ingresos del mes", "Gastos del mes"), listOf(R.id.widget_available_label, R.id.widget_income_label, R.id.widget_expenses_label).map { shown.text(it) })
        assertEquals("Gasto", shown.text(R.id.widget_expense_text))
        assertEquals(schemeOf(ThemeChoice(feminine = true, dark = true)).onSurface.toArgb(), shown.findViewById<TextView>(R.id.widget_available).currentTextColor)
        prefer { copy(language = "en") }
        assertEquals("Available money", summary().text(R.id.widget_available_label))
    }

    @Test
    fun `AC-HOM-015-02 hidden amounts and the app lock leave no figure on the widget`() = runBlocking {
        month()
        val figures = listOf(R.id.widget_available, R.id.widget_income, R.id.widget_expenses)
        prefer { copy(hideAmounts = true) }
        assertEquals(List(3) { "••••••" }, summary().let { v -> figures.map { v.text(it) } })
        prefer { copy(hideAmounts = false) }
        ok(lock.turnOn("4321", "4321", fingerprint = false))
        assertEquals(List(3) { "••••••" }, summary().let { v -> figures.map { v.text(it) } })
        assertEquals(true, summary().visible(R.id.widget_buttons))
    }

    @Test
    fun `AC-HOM-015-03 without a session it asks to sign in`() = runBlocking {
        val shown = summary()
        assertEquals("Sign in to see your money here", shown.text(R.id.widget_message))
        WidgetKind.entries.forEach { kind -> assertEquals(true to false, shown(kind).let { it.visible(R.id.widget_message) to it.visible(R.id.widget_body) }, kind.name) }
    }

    @Test
    fun `AC-AUT-016-01 an ended session hides the figures although its data waits on the phone`() = runBlocking {
        month()
        assertEquals(true, widgets.scene().signedIn)
        sessionEnded = true
        WidgetKind.entries.forEach { kind -> assertEquals(true to false, shown(kind).let { it.visible(R.id.widget_message) to it.visible(R.id.widget_body) }, kind.name) }
    }

    @Test
    fun `AC-HOM-015-04 each button opens the app on its type of transaction`() = runBlocking {
        month()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val shown = widgets.draw(WidgetKind.RECORD, widgets.scene()).apply(activity, FrameLayout(activity))
        assertEquals(listOf("expense", "income", "transfer", null), listOf(R.id.widget_expense, R.id.widget_earn, R.id.widget_transfer, R.id.widget_root).map { activity.opened(shown, it).getStringExtra(Openings.EXTRA_RECORD) })
    }

    @Test
    fun `AC-HOM-015-01 the ones on the phone are drawn again with what changed`() = runBlocking {
        month()
        // Nothing on the phone: nothing to draw.
        widgets.refresh()
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val summary = 1.also { manager.addBoundWidget(it, info(SummaryWidget::class.java)) }
        val record = 2.also { manager.addBoundWidget(it, info(RecordWidget::class.java)) }
        assertEquals(1, AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, SummaryWidget::class.java)).size)
        prefer { copy(numberFormat = "dot_comma") }
        widgets.refresh()
        assertEquals("700.000 COP", manager.getViewFor(summary).text(R.id.widget_available))
        assertEquals("Transfer", manager.getViewFor(record).text(R.id.widget_transfer_text))
        db.close()
        // A database that cannot be read leaves the widget as it was.
        widgets.refresh()
        assertNull(manager.getViewFor(record).findViewById<View>(R.id.widget_available))
    }

    @Test
    fun `AC-HOM-015-01 they are drawn when the phone asks and when the user leaves the app`() = runBlocking {
        month()
        val phone = AppWidgetManager.getInstance(context)
        val manager = shadowOf(phone)
        manager.addBoundWidget(1, info(SummaryWidget::class.java))
        prefer { copy(numberFormat = "dot_comma") }
        SummaryWidget().also { it.widgets = widgets }.onUpdate(context, phone, intArrayOf(1))
        fun reads(amount: String) = repeat(400) {
            if (runCatching { manager.getViewFor(1).text(R.id.widget_available) }.getOrNull() == amount) return
            Thread.sleep(50)
        }.also { assertEquals(amount, manager.getViewFor(1).text(R.id.widget_available)) }
        reads("700.000 COP")
        prefer { copy(numberFormat = "comma_dot") }
        WidgetKeeper { widgets }.onStop(object : androidx.lifecycle.LifecycleOwner { override val lifecycle get() = error("not read") })
        reads("700,000 COP")
    }

    private suspend fun plan(name: String, amount: Long, date: String, wallet: String) = ok(planned.create(PlannedPaymentInput(type = TransactionType.EXPENSE, name = name, categoryId = groceries, accountId = wallet, amountMinor = amount, currency = "COP", paymentMethod = PaymentMethod.CASH, paymentDate = LocalDate.parse(date))))
    private suspend fun budget(name: String, amount: Long, category: String) = ok(budgets.create(BudgetInput(name = name, period = BudgetPeriod.MONTHLY, amountMinor = amount, currency = "COP", categoryIds = listOf(category))))
    private suspend fun goal(name: String, saved: Long, date: String) = ok(goals.create(GoalInput(name = name, targetMinor = 100_000_000, currency = "COP", manualSavedMinor = saved, desiredDate = LocalDate.parse(date), color = "#00943e", icon = "nav_goals")))

    @Test
    fun `AC-HOM-015-06 the eye covers the figures on every widget and shows them again, without uncovering what the app hides`() = runBlocking {
        month()
        val figures = listOf(R.id.widget_available, R.id.widget_income, R.id.widget_expenses)
        touch(WidgetKind.SUMMARY, R.id.widget_eye)
        assertEquals(List(3) { "••••••" }, summary().let { v -> figures.map { v.text(it) } })
        assertEquals("••••••", shown(WidgetKind.FLOW).text(R.id.widget_income))
        assertEquals("Show figures", summary().findViewById<View>(R.id.widget_eye).contentDescription)
        // Only the widgets: the app shows its amounts as before.
        assertEquals(false, db.preferences().get()?.hideAmounts ?: false)
        widgets.cover()
        assertEquals("700,000 COP", summary().text(R.id.widget_available))
        prefer { copy(hideAmounts = true) }
        assertFalse(summary().visible(R.id.widget_eye))
    }

    @Test
    fun `AC-HOM-015-07 income and expenses of the week, the month or the year`() = runBlocking {
        month()
        fun View.read() = listOf(R.id.widget_title, R.id.widget_income, R.id.widget_expenses, R.id.widget_net).map { text(it) }
        assertEquals(listOf("This month", "500,000 COP", "800,000 COP", "You spent 300,000 COP more than came in"), shown(WidgetKind.FLOW, 7).read())
        // The arrow moves only its own widget.
        touch(WidgetKind.FLOW, R.id.widget_next, 7)
        assertEquals("This year", shown(WidgetKind.FLOW, 7).text(R.id.widget_title))
        assertEquals("This month", shown(WidgetKind.FLOW, 8).text(R.id.widget_title))
        widgets.step(WidgetKind.FLOW, 7, 1)
        assertEquals("This week", shown(WidgetKind.FLOW, 7).text(R.id.widget_title))
        FlowWidget().also { it.widgets = widgets }.onDeleted(context, intArrayOf(7))
        assertEquals("This month", shown(WidgetKind.FLOW, 7).text(R.id.widget_title))
    }

    @Test
    fun `AC-HOM-015-08 a budget at a time, with what is left or what went over`() = runBlocking {
        month()
        assertEquals("Create a budget to follow it here", shown(WidgetKind.BUDGET).text(R.id.widget_message))
        val food = budget("Food", 100_000_000, groceries)
        fun View.read() = listOf(R.id.widget_title, R.id.widget_left, R.id.widget_percent, R.id.widget_spent).map { text(it) }
        assertEquals(listOf("Food", "200,000 COP left", "80 %", "800,000 COP spent of 1,000,000 COP"), shown(WidgetKind.BUDGET).read())
        // Alone, there is nowhere to go.
        assertFalse(shown(WidgetKind.BUDGET).visible(R.id.widget_next))
        budget("Small", 50_000_000, groceries)
        // The exceeded one is first, as in the app.
        assertEquals(listOf("Small", "Over by 300,000 COP", "160 %"), shown(WidgetKind.BUDGET).read().take(3))
        widgets.step(WidgetKind.BUDGET, 0, 1)
        assertEquals("Food", shown(WidgetKind.BUDGET).text(R.id.widget_title))
        ok(budgets.delete(food))
        assertEquals("Small", shown(WidgetKind.BUDGET).text(R.id.widget_title))
        widgets.memory.covered = true
        assertEquals(listOf("Small", "••••••", ""), shown(WidgetKind.BUDGET).read().take(3))
    }

    @Test
    fun `AC-HOM-015-09 a goal at a time, with what is saved`() = runBlocking {
        me()
        assertEquals("Create a goal to follow it here", shown(WidgetKind.GOAL).text(R.id.widget_message))
        goal("Trip", 40_000_000, "2026-08-01")
        goal("House", 100_000_000, "2027-08-01")
        fun View.read() = listOf(R.id.widget_goal_name, R.id.widget_percent, R.id.widget_goal_saved).map { text(it) }
        assertEquals(listOf("Trip", "40 %", "400,000 COP"), shown(WidgetKind.GOAL).read())
        widgets.step(WidgetKind.GOAL, 0, -1)
        assertEquals(listOf("House", "100 %", "1,000,000 COP"), shown(WidgetKind.GOAL).read())
    }

    @Test
    fun `AC-HOM-015-10 the payments of the next 30 days, as many as fit, each one opens its own`() = runBlocking {
        me()
        assertEquals("Nothing due in the next 30 days", shown(WidgetKind.PAYMENTS).text(R.id.widget_message))
        val wallet = account("Wallet", balance = 100_000_000)
        val rent = plan("Rent", 90_000_000, "2026-03-10", wallet)
        plan("Internet", 8_000_000, "2026-03-11", wallet)
        plan("Gym", 5_000_000, "2026-03-20", wallet)
        plan("Taxes", 5_000_000, "2026-06-20", wallet)
        fun View.rows() = findViewById<ViewGroup>(R.id.widget_rows).let { rows -> (0 until rows.childCount).map { rows.getChildAt(it) } }
        val tall = shown(WidgetKind.PAYMENTS, size = WidgetSize(320, 300)).rows()
        assertEquals(listOf("Rent" to "Today", "Internet" to "Tomorrow", "Gym" to "Mar 20"), tall.map { it.text(R.id.widget_row_name) to it.text(R.id.widget_row_date) })
        assertEquals(listOf("Rent"), shown(WidgetKind.PAYMENTS, size = WidgetSize(320, 110)).rows().map { it.text(R.id.widget_row_name) })
        // AC-HOM-011-04: an installment says its own amount, not that of the first one of its plan.
        db.plans().upsertPayment(db.plans().payment(rent)!!.copy(id = "tv", name = "TV", installmentPlanId = "plan"))
        db.plans().upsertOccurrence(com.yourfinanceapp.app.core.db.OccurrenceEntity("tv-2", "tv", "2026-03-09", principalMinor = 10_000_000, interestMinor = 2_200_000))
        assertEquals("TV" to "122,000 COP", shown(WidgetKind.PAYMENTS).rows().first().let { it.text(R.id.widget_row_name) to it.text(R.id.widget_row_amount) })
        db.plans().deleteOccurrence("tv-2")
        // Two days later the first ones are overdue, and still first.
        deviceNow = deviceNow.plusSeconds(2 * 86_400)
        prefer { copy(language = "es") }
        assertEquals("Venció el 10 mar", shown(WidgetKind.PAYMENTS).rows().first().text(R.id.widget_row_date))
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val view = widgets.draw(WidgetKind.PAYMENTS, widgets.scene()).apply(activity, FrameLayout(activity))
        val screens = listOf(R.id.widget_row, R.id.widget_new, R.id.widget_root).map { activity.opened(view, it).getStringExtra(Openings.EXTRA_SCREEN)!! }
        assertEquals(listOf(Route.PlannedDetail(rent), Route.EditPlanned(), Route.PlannedPayments), screens.map { WidgetScreens.route(db, it) })
        // Anything can call the app: a payment that is gone opens the list, and an unknown text nothing.
        assertEquals(listOf(Route.PlannedPayments, Route.Budgets, Route.Goals, Route.Statistics(StatisticsSection.CASH_FLOW), null), listOf(WidgetScreens.payment("gone"), "budgets", "goals", "cash_flow", "else").map { WidgetScreens.route(db, it) })
    }

    @Test
    fun `AC-HOM-015-02 with the app lock on, budgets, goals and payments are not written`() = runBlocking {
        month()
        budget("Secret", 100_000_000, groceries)
        ok(lock.turnOn("4321", "4321", fingerprint = false))
        listOf(WidgetKind.FLOW, WidgetKind.BUDGET, WidgetKind.GOAL, WidgetKind.PAYMENTS).forEach { kind ->
            assertEquals("Protected by the app lock, open the app to see it" to false, shown(kind).let { it.text(R.id.widget_message) to it.visible(R.id.widget_body) }, kind.name)
        }
    }

    @Test
    fun `AC-HOM-015-11 a small widget keeps what matters most`() = runBlocking {
        month()
        fun parts(size: WidgetSize) = shown(WidgetKind.SUMMARY, size = size).let { v -> listOf(R.id.widget_bar, R.id.widget_month, R.id.widget_buttons, R.id.widget_expense_text).map { v.visible(it) } }
        assertEquals(listOf(true, true, true, true), parts(WidgetSize(320, 210)))
        assertEquals(listOf(false, true, true, false), parts(WidgetSize(200, 190)))
        assertEquals(listOf(false, false, false, false), parts(WidgetSize(200, 100)))
        // The phone says the size of each one, and asks again when it changes.
        val phone = AppWidgetManager.getInstance(context)
        shadowOf(phone).addBoundWidget(1, info(SummaryWidget::class.java))
        phone.updateAppWidgetOptions(1, Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 200); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 100) })
        widgets.refresh()
        assertFalse(shadowOf(phone).getViewFor(1).visible(R.id.widget_buttons))
    }
}
