package com.yourfinanceapp.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.guardedSuspend
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The widgets the user can place (UI-HOM-009), in the order they are offered. */
enum class WidgetKind(val provider: Class<out MoneyWidgetProvider>, val tag: String, val icon: String, @StringRes val title: Int, @StringRes val description: Int) {
    SUMMARY(SummaryWidget::class.java, "summary", "nav_balance", R.string.widget_summary_name, R.string.widget_summary_description),
    RECORD(RecordWidget::class.java, "record", "act_add", R.string.widget_record_name, R.string.widget_record_description),
    FLOW(FlowWidget::class.java, "flow", "nav_cash_flow", R.string.menu_cash_flow, R.string.widget_flow_description),
    BUDGET(BudgetWidget::class.java, "budget", "nav_budgets", R.string.menu_budgets, R.string.widget_budget_description),
    GOAL(GoalWidget::class.java, "goal", "nav_goals", R.string.menu_goals, R.string.widget_goal_description),
    PAYMENTS(PaymentsWidget::class.java, "payments", "nav_planned_payments", R.string.widget_payments_name, R.string.widget_payments_description),
}

/** Every widget is drawn when the phone asks (added, resized, on starting and every few hours) and when one of its own buttons is touched. */
abstract class MoneyWidgetProvider : AppWidgetProvider() {
    @Inject lateinit var widgets: MoneyWidgets

    private fun work(block: suspend () -> Unit) {
        val pending: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { try { block() } finally { pending?.finish() } }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val kind = WidgetKind.entries.firstOrNull { it.provider == javaClass } ?: return
        if (intent.action == MoneyWidgets.ACTION_COVER || intent.action == MoneyWidgets.ACTION_STEP) work { widgets.touched(kind, intent) }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = work { widgets.refresh() }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) = work { widgets.refresh() }

    override fun onDeleted(context: Context, ids: IntArray) = widgets.memory.forget(ids)
}

/** The available money and the month, with the buttons that record. */
@AndroidEntryPoint
class SummaryWidget : MoneyWidgetProvider()

/** Only the buttons that record. */
@AndroidEntryPoint
class RecordWidget : MoneyWidgetProvider()

/** What came in and went out in the week, the month or the year. */
@AndroidEntryPoint
class FlowWidget : MoneyWidgetProvider()

/** One budget at a time. */
@AndroidEntryPoint
class BudgetWidget : MoneyWidgetProvider()

/** One goal at a time. */
@AndroidEntryPoint
class GoalWidget : MoneyWidgetProvider()

/** The planned payments of the next days. */
@AndroidEntryPoint
class PaymentsWidget : MoneyWidgetProvider()

/** The widgets follow what changed in the app as soon as the user leaves it. */
class WidgetKeeper(private val widgets: () -> MoneyWidgets) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStop(owner: LifecycleOwner) {
        scope.launch { guardedSuspend("widgets", Unit) { widgets().refresh() } }
    }
}
