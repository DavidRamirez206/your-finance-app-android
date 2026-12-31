package com.yourfinanceapp.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.widget.RemoteViews
import com.yourfinanceapp.app.MainActivity
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.shell.Openings
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The place a widget takes, in dp; the phone may not have said it yet. */
data class WidgetSize(val width: Int = 320, val height: Int = 210)

/** What every widget needs to be drawn: whose data, how to write it and in which colors. */
class WidgetScene(
    val signedIn: Boolean,
    /** Anyone who holds the phone sees the widget: with the app lock on, nothing of the user leaves the app (BR-HOM-007). */
    val locked: Boolean,
    /** The app itself hides the amounts: a widget cannot uncover them. */
    val hiddenByApp: Boolean,
    val display: Display,
    val texts: Context,
    val colors: WidgetColors,
    val art: WidgetArt,
) {
    val hidden: Boolean get() = display.hideAmounts
    fun text(id: Int, vararg with: Any): String = texts.getString(id, *with)
}

/** Computes and draws the widgets of the home screen of the phone, with the same figures as the app (ADR-0041). */
class MoneyWidgets(
    private val context: Context,
    private val db: AppDatabase,
    private val statistics: StatisticsUseCases,
    private val budgets: BudgetUseCases,
    private val goals: GoalUseCases,
    private val planned: PlannedPaymentUseCases,
    private val lock: DeviceLock,
    /** FR-AUT-016: the session ended and its data waits here for its user. */
    private val sessionEnded: () -> Boolean = { false },
) {
    val memory = WidgetMemory(context)
    private val manager get() = AppWidgetManager.getInstance(context)

    /** Draws every widget again; without any on the phone nothing is read. */
    suspend fun refresh() = guardedSuspend("widgets", Unit) {
        val placed = WidgetKind.entries.flatMap { kind -> manager.getAppWidgetIds(ComponentName(context, kind.provider)).map { kind to it } }
        if (placed.isEmpty()) return@guardedSuspend
        val scene = scene()
        placed.forEach { (kind, id) -> manager.updateAppWidget(id, draw(kind, scene, id, size(id))) }
    }

    /** One of its own buttons, touched on the phone. */
    suspend fun touched(kind: WidgetKind, intent: Intent) = when (intent.action) {
        ACTION_COVER -> cover()
        ACTION_STEP -> step(kind, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID), intent.getIntExtra(EXTRA_BY, 1))
        else -> Unit
    }

    /** The eye of a widget: covers the figures on all of them, or shows them again. */
    suspend fun cover() { memory.covered = !memory.covered; refresh() }

    /** The arrows of a widget: the next or the previous period, budget or goal. */
    suspend fun step(kind: WidgetKind, id: Int, by: Int) = guardedSuspend("widgets", Unit) {
        val options = when (kind) {
            WidgetKind.FLOW -> PERIODS.map { it.code }
            WidgetKind.BUDGET -> budgets.list().map { it.budget.id }
            WidgetKind.GOAL -> db.planning().goals().map { it.id }
            else -> emptyList()
        }
        val shown = memory.choice(id)?.takeIf { it in options } ?: if (kind == WidgetKind.FLOW) PeriodOption.THIS_MONTH.code else options.firstOrNull()
        options.step(shown, by)?.let { memory.choose(id, it) }
        refresh()
    }

    /** The phone gives the size upright as the smallest width and the largest height. */
    private fun size(id: Int): WidgetSize = manager.getAppWidgetOptions(id).let { o ->
        val width = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val height = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        WidgetSize().let { usual -> WidgetSize(if (width > 0) width else usual.width, if (height > 0) height else usual.height) }
    }

    suspend fun scene(): WidgetScene {
        val preferences = db.preferences().get() ?: PreferencesEntity()
        val local = db.currencies().local()?.code
        val hiddenByApp = preferences.hideAmounts || lock.enabled
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val colors = WidgetColors(preferences.let { ThemeChoice.from(it.theme, it.appearanceMode, it.whiteText, it.darkIconColors, systemDark = dark, reduceMotion = true) })
        return WidgetScene(
            signedIn = db.profile().get() != null && local != null && !sessionEnded(),
            locked = lock.enabled, hiddenByApp = hiddenByApp,
            Display(
                runCatching { NumberFormat.fromCode(preferences.numberFormat) }.getOrDefault(NumberFormat.COMMA_DOT),
                hideAmounts = hiddenByApp || memory.covered, local ?: "USD", preferences.language,
            ),
            // The texts in the language of the app, whatever the phone's (ADR-0013).
            context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(preferences.language)) }),
            colors, WidgetArt(context, colors),
        )
    }

    suspend fun draw(kind: WidgetKind, scene: WidgetScene, id: Int = 0, size: WidgetSize = WidgetSize()): RemoteViews = when (kind) {
        WidgetKind.SUMMARY -> summary(scene, size)
        WidgetKind.RECORD -> record(scene, size)
        WidgetKind.FLOW -> flow(scene, id, size)
        WidgetKind.BUDGET -> budget(scene, id, size)
        WidgetKind.GOAL -> goal(scene, id)
        WidgetKind.PAYMENTS -> payments(scene, size)
    }

    // ---- each widget ----

    private suspend fun summary(scene: WidgetScene, size: WidgetSize): RemoteViews = card(R.layout.widget_summary, scene, message = signedOut(scene)) {
        val colors = scene.colors; val display = scene.display; val local = display.localCurrency
        val month = statistics.cashFlow(PeriodOption.THIS_MONTH)
        write(R.id.widget_available_label, scene.text(R.string.home_available), colors.soft)
        write(R.id.widget_available, display.shown(statistics.available(), local), colors.text)
        eye(this, scene)
        val whole = month.incomeMinor + month.expensesMinor
        show(R.id.widget_bar, size.height >= 200 && whole > 0)
        setImageViewBitmap(R.id.widget_bar, scene.art.bar(size.width - 32f, 8f, share(month.expensesMinor, month.incomeMinor, scene), colors.expense))
        show(R.id.widget_month, size.height >= 180)
        write(R.id.widget_income_label, scene.text(R.string.widget_income), colors.soft)
        write(R.id.widget_income, display.shown(month.incomeMinor, local), colors.figure(colors.income))
        write(R.id.widget_expenses_label, scene.text(R.string.widget_expenses), colors.soft)
        write(R.id.widget_expenses, display.shown(month.expensesMinor, local), colors.figure(colors.expense))
        show(R.id.widget_buttons, size.height >= 130)
        buttons(this, scene, wide = size.width >= 250)
    }

    private fun record(scene: WidgetScene, size: WidgetSize): RemoteViews = card(R.layout.widget_record, scene, signedOut(scene)) { buttons(this, scene, wide = size.width >= 250) }

    private suspend fun flow(scene: WidgetScene, id: Int, size: WidgetSize): RemoteViews = card(R.layout.widget_flow, scene, guarded(scene), WidgetScreens.FLOW) {
        val colors = scene.colors; val display = scene.display
        val period = PERIODS.firstOrNull { it.code == memory.choice(id) } ?: PeriodOption.THIS_MONTH
        val flow = statistics.cashFlow(period)
        header(this, scene, WidgetKind.FLOW, id, scene.text(Labels.period(period)), arrows = true)
        val most = maxOf(flow.incomeMinor, flow.expensesMinor)
        listOf(
            Line(R.id.widget_income_label, R.id.widget_income, R.id.widget_income_bar, R.string.widget_in, flow.incomeMinor, colors.income),
            Line(R.id.widget_expenses_label, R.id.widget_expenses, R.id.widget_expenses_bar, R.string.widget_out, flow.expensesMinor, colors.expense),
        ).forEach { line ->
            write(line.label, scene.text(line.text), colors.soft)
            write(line.value, display.shown(line.minor, display.localCurrency), colors.figure(line.color))
            setImageViewBitmap(line.bar, scene.art.bar(size.width - 32f, 8f, share(line.minor, most, scene), line.color))
        }
        // Hidden figures do not say either whether money was left or missing.
        show(R.id.widget_net, size.height >= 150 && !scene.hidden)
        write(R.id.widget_net, scene.text(if (flow.netMinor < 0) R.string.widget_missing else R.string.widget_kept, display.shown(kotlin.math.abs(flow.netMinor), display.localCurrency)), colors.text)
    }

    private suspend fun budget(scene: WidgetScene, id: Int, size: WidgetSize): RemoteViews {
        val all = if (guarded(scene) != null) emptyList() else budgets.list()
        val message = guarded(scene) ?: scene.text(R.string.widget_no_budgets).takeIf { all.isEmpty() }
        return card(R.layout.widget_budget, scene, message, WidgetScreens.BUDGETS) {
            val colors = scene.colors
            val shown = all.firstOrNull { it.budget.id == memory.choice(id) } ?: all.first()
            val money = { minor: Long -> scene.display.shown(minor, shown.budget.currency) }
            val progress = shown.progress
            val over = progress.exceeded && !scene.hidden
            val color = if (over) colors.expense else colors.primary
            header(this, scene, WidgetKind.BUDGET, id, shown.budget.name, arrows = all.size > 1)
            write(R.id.widget_left, if (scene.hidden) money(0) else scene.text(if (over) R.string.widget_over else R.string.bud_left, money(kotlin.math.abs(progress.leftMinor))), if (over) colors.figure(colors.expense) else colors.text)
            write(R.id.widget_percent, if (scene.hidden) "" else "${progress.percentUsed.setScale(0, RoundingMode.HALF_UP)} %", colors.soft)
            setImageViewBitmap(R.id.widget_bar, scene.art.bar(size.width - 32f, 12f, if (scene.hidden) null else progress.percentUsed.toFloat() / 100f, color))
            show(R.id.widget_spent, size.height >= 140)
            write(R.id.widget_spent, scene.text(R.string.widget_spent_of, money(progress.spentMinor), money(progress.amountMinor)), colors.soft)
        }
    }

    private suspend fun goal(scene: WidgetScene, id: Int): RemoteViews {
        val all = if (guarded(scene) != null) emptyList() else db.planning().goals()
        val shown = all.firstOrNull { it.id == memory.choice(id) } ?: all.firstOrNull()
        val progress = shown?.let { goals.progress(it.id) }
        return card(R.layout.widget_goal, scene, guarded(scene) ?: scene.text(R.string.widget_no_goals).takeIf { progress == null }, WidgetScreens.GOALS) {
            val colors = scene.colors; val color = if (progress!!.reached && !scene.hidden) colors.income else colors.primary
            setImageViewBitmap(R.id.widget_ring, scene.art.ring(120f, if (scene.hidden) null else progress.percent.toFloat() / 100f, color))
            setImageViewBitmap(R.id.widget_goal_icon, scene.art.icon(shown!!.icon, color, 28f))
            write(R.id.widget_percent, if (scene.hidden) "" else "${progress.percent.setScale(0, RoundingMode.HALF_UP)} %", colors.text)
            write(R.id.widget_goal_name, shown.name, colors.text)
            write(R.id.widget_goal_saved, scene.display.shown(progress.savedMinor, shown.currency), colors.soft)
            arrows(this, scene, WidgetKind.GOAL, id, all.size > 1)
        }
    }

    private suspend fun payments(scene: WidgetScene, size: WidgetSize): RemoteViews {
        val today = planned.today()
        val rows = if (guarded(scene) != null) emptyList() else db.plans().pendingBetween(LocalDate.ofEpochDay(0).toString(), today.plusDays(DAYS).toString()).mapNotNull { o -> db.plans().payment(o.plannedPaymentId)?.let { o to it } }
        return card(R.layout.widget_payments, scene, guarded(scene) ?: scene.text(R.string.widget_no_payments).takeIf { rows.isEmpty() }, WidgetScreens.PAYMENTS) {
            val colors = scene.colors
            val icons = db.ledger().categories().associate { it.id to it.icon }
            header(this, scene, WidgetKind.PAYMENTS, 0, scene.text(R.string.widget_payments_name), arrows = false)
            setImageViewBitmap(R.id.widget_new, scene.art.icon("act_add", colors.primary, 32f, faint(colors.primary)))
            setContentDescription(R.id.widget_new, scene.text(R.string.widget_new_payment))
            setOnClickPendingIntent(R.id.widget_new, open(screen = WidgetScreens.NEW_PAYMENT))
            removeAllViews(R.id.widget_rows)
            // As many as fit whole: what is left out is one touch away.
            rows.take(((size.height - 72) / 46).coerceIn(1, 6)).forEach { (occurrence, plan) ->
                val due = LocalDate.parse(occurrence.dueDate)
                val color = when (plan.type) { TransactionType.INCOME.code -> colors.income; TransactionType.TRANSFER.code -> colors.primary; else -> colors.expense }
                addView(R.id.widget_rows, RemoteViews(context.packageName, R.layout.widget_payment_row).apply {
                    setImageViewBitmap(R.id.widget_row_icon, scene.art.icon(icons[plan.categoryId] ?: "nav_planned_payments", color, 34f, faint(color)))
                    write(R.id.widget_row_name, plan.name, colors.text)
                    write(R.id.widget_row_date, dueText(scene, due, today), if (due < today) colors.figure(colors.expense) else colors.soft)
                    write(R.id.widget_row_amount, scene.display.shown(occurrence.amountMinor(plan), plan.currency), colors.text)
                    setOnClickPendingIntent(R.id.widget_row, open(screen = WidgetScreens.payment(plan.id)))
                })
            }
        }
    }

    // ---- shared pieces ----

    private class Line(val label: Int, val value: Int, val bar: Int, val text: Int, val minor: Long, val color: Int)

    private fun signedOut(scene: WidgetScene) = if (scene.signedIn) null else scene.text(R.string.widget_signed_out)

    /** Budgets, goals and payments have names: with the app lock on they are not written either. */
    private fun guarded(scene: WidgetScene) = signedOut(scene) ?: if (scene.locked) scene.text(R.string.widget_locked) else null

    private fun share(part: Long, whole: Long, scene: WidgetScene): Float? = if (scene.hidden) null else if (whole <= 0) (if (part > 0) 1f else 0f) else part.toFloat() / whole

    private fun dueText(scene: WidgetScene, due: LocalDate, today: LocalDate): String {
        val date = DateTimeFormatter.ofPattern(scene.text(R.string.widget_date), Locale.forLanguageTag(scene.display.language)).format(due).replace(".", "")
        return when {
            due < today -> scene.text(R.string.widget_overdue, date)
            due == today -> scene.text(R.string.period_today)
            due == today.plusDays(1) -> scene.text(R.string.widget_tomorrow)
            else -> date
        }
    }

    /** The card in the colors of the theme, with [body] or, instead, the [message] that says why there is nothing. */
    private inline fun card(layout: Int, scene: WidgetScene, message: String?, screen: String? = null, body: RemoteViews.() -> Unit): RemoteViews = RemoteViews(context.packageName, layout).apply {
        setInt(R.id.widget_card, "setColorFilter", scene.colors.card)
        show(R.id.widget_body, message == null)
        show(R.id.widget_message, message != null)
        write(R.id.widget_message, message.orEmpty(), scene.colors.text)
        setOnClickPendingIntent(R.id.widget_root, open(screen = screen))
        if (message == null) body()
    }

    private fun RemoteViews.write(id: Int, text: String, color: Int) { setTextViewText(id, text); setTextColor(id, color) }
    private fun RemoteViews.show(id: Int, shown: Boolean) = setViewVisibility(id, if (shown) View.VISIBLE else View.GONE)

    private fun header(views: RemoteViews, scene: WidgetScene, kind: WidgetKind, id: Int, title: String, arrows: Boolean) = with(views) {
        setImageViewBitmap(R.id.widget_header_icon, scene.art.icon(kind.icon, scene.colors.icon, 32f, faint(scene.colors.primary)))
        write(R.id.widget_title, title, scene.colors.text)
        if (kind != WidgetKind.PAYMENTS) arrows(this, scene, kind, id, arrows)
    }

    private fun arrows(views: RemoteViews, scene: WidgetScene, kind: WidgetKind, id: Int, shown: Boolean) = listOf(
        Triple(R.id.widget_previous, -1, R.string.widget_previous), Triple(R.id.widget_next, 1, R.string.widget_next),
    ).forEach { (view, by, label) ->
        views.setViewVisibility(view, if (shown) View.VISIBLE else View.INVISIBLE)
        views.setImageViewBitmap(view, scene.art.chevron(by, scene.colors.soft))
        views.setContentDescription(view, scene.text(label))
        views.setOnClickPendingIntent(view, act(kind, ACTION_STEP, id, by))
    }

    private fun eye(views: RemoteViews, scene: WidgetScene) {
        views.setViewVisibility(R.id.widget_eye, if (scene.hiddenByApp) View.GONE else View.VISIBLE)
        views.setImageViewBitmap(R.id.widget_eye, scene.art.icon(if (scene.hidden) "act_show" else "act_hide", scene.colors.soft, 22f))
        views.setContentDescription(R.id.widget_eye, scene.text(if (scene.hidden) R.string.widget_uncover else R.string.widget_cover))
        views.setOnClickPendingIntent(R.id.widget_eye, act(WidgetKind.SUMMARY, ACTION_COVER, 0, 0))
    }

    private fun buttons(views: RemoteViews, scene: WidgetScene, wide: Boolean) = BUTTONS.forEach { b ->
        val color = when (b.type) { TransactionType.EXPENSE -> scene.colors.expense; TransactionType.INCOME -> scene.colors.income; TransactionType.TRANSFER -> scene.colors.transfer }
        val label = scene.text(b.label)
        views.setInt(b.shape, "setColorFilter", color)
        views.setInt(b.shape, "setImageAlpha", 0x29)
        views.setImageViewBitmap(b.icon, scene.art.icon("trx_${b.type.code}", color, 20f))
        // Without room for the word the icon stays alone, and says it to a screen reader.
        views.setViewVisibility(b.text, if (wide) View.VISIBLE else View.GONE)
        views.setTextViewText(b.text, label)
        views.setTextColor(b.text, scene.colors.text)
        views.setContentDescription(b.button, label)
        views.setOnClickPendingIntent(b.button, open(record = b.type.code))
    }

    /** Opens the app, on a new transaction or on a screen when given; what was being typed in it stays. */
    private fun open(record: String? = null, screen: String? = null): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // The action tells one from another: without it the phone would reuse the same one for all.
            .setAction("com.yourfinanceapp.widget.${record ?: screen ?: "open"}")
            .apply { record?.let { putExtra(Openings.EXTRA_RECORD, it) }; screen?.let { putExtra(Openings.EXTRA_SCREEN, it) } },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Something the widget does by itself, without opening the app. */
    private fun act(kind: WidgetKind, action: String, id: Int, by: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id * 2 + if (by > 0) 1 else 0,
        Intent(context, kind.provider).setAction(action).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(EXTRA_BY, by),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private class Button(val type: TransactionType, val label: Int, val button: Int, val shape: Int, val icon: Int, val text: Int)

    companion object {
        const val ACTION_STEP = "com.yourfinanceapp.widget.STEP"
        const val ACTION_COVER = "com.yourfinanceapp.widget.COVER"
        const val EXTRA_BY = "by"

        /** How far ahead the payments go; the overdue ones are always first. */
        const val DAYS = 30L
        val PERIODS = listOf(PeriodOption.THIS_WEEK, PeriodOption.THIS_MONTH, PeriodOption.THIS_YEAR)
        private val BUTTONS = listOf(
            Button(TransactionType.EXPENSE, R.string.trx_expense, R.id.widget_expense, R.id.widget_expense_shape, R.id.widget_expense_icon, R.id.widget_expense_text),
            Button(TransactionType.INCOME, R.string.trx_income, R.id.widget_earn, R.id.widget_earn_shape, R.id.widget_earn_icon, R.id.widget_earn_text),
            Button(TransactionType.TRANSFER, R.string.trx_transfer, R.id.widget_transfer, R.id.widget_transfer_shape, R.id.widget_transfer_icon, R.id.widget_transfer_text),
        )
    }
}
