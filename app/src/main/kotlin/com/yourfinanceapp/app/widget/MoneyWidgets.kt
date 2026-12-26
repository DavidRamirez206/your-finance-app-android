package com.yourfinanceapp.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yourfinanceapp.app.MainActivity
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.shell.Openings
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.schemeOf
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.time.PeriodOption
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** What the widgets show; [figures] is null when nobody is signed in on this device (FR-HOM-015). */
data class WidgetState(val preferences: PreferencesEntity, val figures: WidgetFigures?)

/** The available money and the income and expenses of the month, already written: hidden ones never leave the app (BR-HOM-007). */
data class WidgetFigures(val available: String, val income: String, val expenses: String)

/** Computes and draws the widgets of the home screen of the phone (ADR-0041). */
class MoneyWidgets(private val context: Context, private val db: AppDatabase, private val statistics: StatisticsUseCases, private val lock: DeviceLock) {
    private val manager get() = AppWidgetManager.getInstance(context)
    private fun ids(widget: Class<*>): IntArray = manager.getAppWidgetIds(ComponentName(context, widget))

    /** Draws every widget again; without any on the phone nothing is read. */
    suspend fun refresh() = guardedSuspend("widgets", Unit) {
        val summaries = ids(SummaryWidget::class.java)
        val records = ids(RecordWidget::class.java)
        if (summaries.isEmpty() && records.isEmpty()) return@guardedSuspend
        val state = state()
        if (summaries.isNotEmpty()) manager.updateAppWidget(summaries, summary(state))
        if (records.isNotEmpty()) manager.updateAppWidget(records, record(state))
    }

    suspend fun state(): WidgetState {
        val preferences = db.preferences().get() ?: PreferencesEntity()
        val local = db.currencies().local()?.code
        if (db.profile().get() == null || local == null) return WidgetState(preferences, null)
        val display = Display(
            runCatching { NumberFormat.fromCode(preferences.numberFormat) }.getOrDefault(NumberFormat.COMMA_DOT),
            // Anyone who holds the phone sees the widget: with the app lock on, its figures stay inside the app.
            hideAmounts = preferences.hideAmounts || lock.enabled, local, preferences.language,
        )
        val month = statistics.cashFlow(PeriodOption.THIS_MONTH)
        return WidgetState(preferences, WidgetFigures(display.shown(statistics.available(), local), display.shown(month.incomeMinor, local), display.shown(month.expensesMinor, local)))
    }

    /** The texts in the language of the app, whatever the phone's (ADR-0013). */
    private fun texts(state: WidgetState): Context =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(state.preferences.language)) })

    fun summary(state: WidgetState): RemoteViews = RemoteViews(context.packageName, R.layout.widget_summary).apply {
        val texts = texts(state)
        val colors = paint(this, state)
        val figures = state.figures
        setViewVisibility(R.id.widget_figures, if (figures == null) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.widget_signed_out, if (figures == null) View.VISIBLE else View.GONE)
        setTextViewText(R.id.widget_signed_out, texts.getString(R.string.widget_signed_out))
        setTextColor(R.id.widget_signed_out, colors.onSurface.toArgb())
        listOf(
            Triple(R.id.widget_available_label, R.id.widget_available, texts.getString(R.string.home_available) to figures?.available),
            Triple(R.id.widget_income_label, R.id.widget_income, texts.getString(R.string.widget_income) to figures?.income),
            Triple(R.id.widget_expenses_label, R.id.widget_expenses, texts.getString(R.string.widget_expenses) to figures?.expenses),
        ).forEach { (label, value, text) ->
            setTextViewText(label, text.first); setTextColor(label, colors.onSurfaceVariant.toArgb())
            setTextViewText(value, text.second.orEmpty()); setTextColor(value, colors.onSurface.toArgb())
        }
        buttons(this, state, texts)
    }

    fun record(state: WidgetState): RemoteViews = RemoteViews(context.packageName, R.layout.widget_record).apply {
        paint(this, state)
        buttons(this, state, texts(state))
    }

    /** The card in the colors of the theme in use; touching it opens the app. */
    private fun paint(views: RemoteViews, state: WidgetState) = schemeOf(choice(state)).also { colors ->
        views.setInt(R.id.widget_card, "setColorFilter", colors.surface.toArgb())
        views.setOnClickPendingIntent(R.id.widget_root, open(null))
    }

    private fun buttons(views: RemoteViews, state: WidgetState, texts: Context) {
        val colors = schemeOf(choice(state))
        views.setViewVisibility(R.id.widget_buttons, if (state.figures == null) View.GONE else View.VISIBLE)
        BUTTONS.forEach { (type, ids) ->
            val label = when (type) { TransactionType.EXPENSE -> R.string.trx_expense; TransactionType.INCOME -> R.string.trx_income; TransactionType.TRANSFER -> R.string.trx_transfer }
            views.setTextViewText(ids.text, texts.getString(label))
            views.setTextColor(ids.text, colors.onPrimaryContainer.toArgb())
            views.setInt(ids.shape, "setColorFilter", colors.primaryContainer.toArgb())
            views.setOnClickPendingIntent(ids.button, open(type.code))
        }
    }

    private fun choice(state: WidgetState): ThemeChoice {
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return state.preferences.let { ThemeChoice.from(it.theme, it.appearanceMode, it.whiteText, it.darkIconColors, systemDark = dark, reduceMotion = true) }
    }

    /** Opens the app, on a new transaction of [record] when given; what was being typed in it stays. */
    private fun open(record: String?): PendingIntent = PendingIntent.getActivity(
        context, record.hashCode(),
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setAction("com.yourfinanceapp.widget.${record ?: "open"}").apply { if (record != null) putExtra(Openings.EXTRA_RECORD, record) },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private class Button(val button: Int, val shape: Int, val text: Int)

    private companion object {
        val BUTTONS = mapOf(
            TransactionType.EXPENSE to Button(R.id.widget_expense, R.id.widget_expense_shape, R.id.widget_expense_text),
            TransactionType.INCOME to Button(R.id.widget_earn, R.id.widget_earn_shape, R.id.widget_earn_text),
            TransactionType.TRANSFER to Button(R.id.widget_transfer, R.id.widget_transfer_shape, R.id.widget_transfer_text),
        )
    }
}

/** Both widgets are drawn the same way when the phone asks: when one is added, on starting and every few hours. */
abstract class MoneyWidgetProvider : AppWidgetProvider() {
    @Inject lateinit var widgets: MoneyWidgets

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { try { widgets.refresh() } finally { pending?.finish() } }
    }
}

/** The available money and the month, with the buttons that record. */
@AndroidEntryPoint
class SummaryWidget : MoneyWidgetProvider()

/** Only the buttons that record. */
@AndroidEntryPoint
class RecordWidget : MoneyWidgetProvider()

/** The widgets follow what changed in the app as soon as the user leaves it. */
class WidgetKeeper(private val widgets: () -> MoneyWidgets) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStop(owner: LifecycleOwner) {
        scope.launch { guardedSuspend("widgets", Unit) { widgets().refresh() } }
    }
}
