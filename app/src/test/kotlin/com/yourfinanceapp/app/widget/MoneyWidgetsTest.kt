package com.yourfinanceapp.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.MainActivity
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Openings
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.schemeOf
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import androidx.compose.ui.graphics.toArgb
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
    private val widgets by lazy { MoneyWidgets(context, db, StatisticsUseCases(StatisticsSource(db, DeviceRates(db), clock)), lock) }

    private fun drawn(views: RemoteViews): View = views.apply(context, FrameLayout(context))
    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.visible(id: Int) = findViewById<View>(id).visibility == View.VISIBLE
    private fun summary() = runBlocking { drawn(widgets.summary(widgets.state())) }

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
        assertEquals(listOf("700.000,00 COP", "500.000,00 COP", "800.000,00 COP"), listOf(R.id.widget_available, R.id.widget_income, R.id.widget_expenses).map { shown.text(it) })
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
        assertEquals("Sign in to see your money here", shown.text(R.id.widget_signed_out))
        assertEquals(listOf(true, false, false), listOf(R.id.widget_signed_out, R.id.widget_figures, R.id.widget_buttons).map { shown.visible(it) })
        assertFalse(drawn(widgets.record(widgets.state())).visible(R.id.widget_buttons))
    }

    @Test
    fun `AC-HOM-015-04 each button opens the app on its type of transaction`() = runBlocking {
        month()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val shown = widgets.record(widgets.state()).apply(activity, FrameLayout(activity))
        fun opened(id: Int): String? {
            shown.findViewById<View>(id).performClick()
            val intent = assertNotNull(shadowOf(context as android.app.Application).nextStartedActivity)
            assertEquals(MainActivity::class.java.name, intent.component?.className)
            return intent.getStringExtra(Openings.EXTRA_RECORD)
        }
        assertEquals(listOf("expense", "income", "transfer", null), listOf(R.id.widget_expense, R.id.widget_earn, R.id.widget_transfer, R.id.widget_root).map { opened(it) })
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
        assertEquals("700.000,00 COP", manager.getViewFor(summary).text(R.id.widget_available))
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
        fun reads(amount: String) = repeat(100) {
            if (runCatching { manager.getViewFor(1).text(R.id.widget_available) }.getOrNull() == amount) return
            Thread.sleep(50)
        }.also { assertEquals(amount, manager.getViewFor(1).text(R.id.widget_available)) }
        reads("700.000,00 COP")
        prefer { copy(numberFormat = "comma_dot") }
        WidgetKeeper { widgets }.onStop(object : androidx.lifecycle.LifecycleOwner { override val lifecycle get() = error("not read") })
        reads("700,000.00 COP")
    }
}
