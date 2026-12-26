package com.yourfinanceapp.app.statistics.domain

import android.content.Context
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.Advice
import com.yourfinanceapp.rules.statistics.AdviceRules
import com.yourfinanceapp.rules.statistics.Balances
import com.yourfinanceapp.rules.statistics.BudgetState
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.CashStatements
import com.yourfinanceapp.rules.statistics.Credit
import com.yourfinanceapp.rules.statistics.Flows
import com.yourfinanceapp.rules.statistics.MoneyHabits
import com.yourfinanceapp.rules.statistics.Nature
import com.yourfinanceapp.rules.statistics.Outlook
import com.yourfinanceapp.rules.statistics.SmallExpenses
import com.yourfinanceapp.rules.time.Period
import com.yourfinanceapp.rules.time.PeriodOption
import java.math.BigDecimal
import java.time.LocalDate

/** The advice for the user now, the most pressing first, and how many pieces they hid (FR-STA-027). */
data class AdviceView(val advice: List<Advice> = emptyList(), val hidden: Int = 0, val enoughDays: Boolean = true)

/** The advice the user hid, on this device and until a day (BR-STA-018). */
class HiddenAdvice(context: Context) {
    private val prefs = context.getSharedPreferences("advice", Context.MODE_PRIVATE)

    fun hide(key: String, today: LocalDate) = prefs.edit().putLong(key, today.plusDays(AdviceRules.HIDDEN_DAYS).toEpochDay()).apply()

    fun isHidden(key: String, today: LocalDate): Boolean = today.toEpochDay() < prefs.getLong(key, 0)

    fun showAll() = prefs.edit().clear().apply()
}

/** FR-STA-027: advice from what the user recorded, computed on the device; nothing leaves it. */
class AdviceUseCases(private val source: StatisticsSource, private val statistics: StatisticsUseCases, private val budgets: BudgetUseCases, private val hidden: HiddenAdvice) {
    suspend fun view(): AdviceView {
        val today = source.today()
        val habits = habits(today)
        val (hiddenNow, shown) = AdviceRules.of(habits).partition { hidden.isHidden(it.key, today) }
        return AdviceView(shown, hiddenNow.size, habits.days >= AdviceRules.MIN_DAYS)
    }

    /** Before borrowing the warning is always given, hidden or not. */
    suspend fun beforeBorrowing(): Advice? = AdviceRules.beforeBorrowing(AdviceRules.of(habits(source.today())))

    suspend fun hide(advice: Advice) = hidden.hide(advice.key, source.today())

    fun showAll() = hidden.showAll()

    private suspend fun habits(today: LocalDate): MoneyHabits {
        val calculator = source.calculator()
        val transactions = source.transactions()
        val accounts = source.accounts()
        val occurrences = source.occurrences()
        val first = transactions.minOfOrNull { it.date } ?: today
        val window = AdviceRules.window(today, first)
        // What is already due and not paid still has to be paid.
        val pending = Period(LocalDate.ofEpochDay(0), PeriodOption.NEXT_30_DAYS.resolve(today, calculator).end)
        val lately = PeriodOption.LAST_30_DAYS.resolve(today, calculator)
        return MoneyHabits(
            days = AdviceRules.daysOf(window),
            flow = Flows.cashFlow(transactions, window),
            borrowedMinor = source.everydayMoney(window).moves.filter { it.date in window }.filter { move ->
                val line = CashStatements.lineOf(move)
                move.deltaMinor > 0 && (line == CashLine.BORROWED || (line == CashLine.CREDIT_TAKEN && move.other != AccountType.MORTGAGE))
            }.sumOf { Conversion.convert(it.deltaMinor, it.rateToLocal) },
            wantMinor = Flows.expensesByNature(transactions, window)[Nature.WANT] ?: 0,
            liquidMinor = Balances.liquidMinor(accounts),
            paymentsMinor = Outlook.plannedTotalMinor(occurrences, pending, TransactionType.EXPENSE),
            plannedIncomeMinor = Outlook.plannedTotalMinor(occurrences, pending, TransactionType.INCOME),
            averageExpensesMinor = Flows.averageMonthly(transactions, Flows.completeMonths(today, calculator, first), TransactionType.EXPENSE),
            debtRatioPercent = statistics.debtToIncome().percent,
            credit = Credit.utilization(accounts),
            small = (source.smallExpenseLimit() ?: SmallExpenses.suggestedLimit(transactions, today))?.let { SmallExpenses.of(transactions, lately, it, today) },
            budgets = budgets.list().filter { status -> status.budget.endDate?.let(LocalDate::parse)?.isBefore(today) != true }
                .map { BudgetState(it.budget.id, it.budget.name, it.budget.currency, it.progress, it.projection) },
        )
    }
}
