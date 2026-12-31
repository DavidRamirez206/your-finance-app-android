package com.yourfinanceapp.app.ui.shell

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Every screen the app can show (ADR-0036); saved with the back stack. */
@Serializable
sealed interface Route : NavKey {
    @Serializable data object Home : Route
    @Serializable data object Accounts : Route
    @Serializable data object Debts : Route
    @Serializable data object Records : Route
    @Serializable data class Statistics(val section: StatisticsSection) : Route
    @Serializable data object PlannedPayments : Route
    @Serializable data object Budgets : Route
    @Serializable data object Goals : Route
    @Serializable data object ShoppingLists : Route
    @Serializable data object Warranties : Route
    @Serializable data object GroupSharing : Route
    @Serializable data object Settings : Route
    @Serializable data object Notifications : Route

    /** BR-XCT-005: the changes still to upload, a stopped one to send again or give up. */
    @Serializable data object PendingChanges : Route

    /** FR-NOT-003: the switches and reminder times of the notifications. */
    @Serializable data object NotificationSettings : Route

    /** FR-SET-004 to FR-SET-006, FR-SET-011: the other settings. */
    @Serializable data object SecuritySettings : Route
    @Serializable data object AdvancedSettings : Route
    @Serializable data object AppearanceSettings : Route
    @Serializable data object Rates : Route
    @Serializable data object About : Route

    /** FR-XCT-013: the ideas about money behind the app. */
    @Serializable data object Learn : Route
    /** FR-SET-007: a legal document, "terms" or "privacy". */
    @Serializable data class Legal(val document: String) : Route

    /** FR-AUT-008 to FR-AUT-011, FR-SET-008 to FR-SET-010: the profile, and personal data and privacy. */
    @Serializable data object Profile : Route
    @Serializable data object Privacy : Route

    /** FR-TRX-001 to FR-TRX-003: a new income, expense or transfer, optionally from an account; of a shopping list, with its [note], in its [currency] and marking its [itemIds] as recorded (FR-SHP-010, BR-SHP-008); or the same as [repeatId] (FR-TRX-030). */
    @Serializable data class NewTransaction(
        val accountId: String? = null, val type: String? = null, val amountMinor: Long? = null,
        val currency: String? = null, val note: String? = null, val repeatId: String? = null, val listId: String? = null, val itemIds: List<String> = emptyList(),
    ) : Route

    /** FR-TRX-025: the latest transaction of its accounts, edited in every field. */
    @Serializable data class EditTransaction(val transactionId: String) : Route

    /** FR-ACC-001: a new account, of [type] when it is asked for from somewhere that needs one (FR-DBT-003), or the edition of [accountId]. */
    @Serializable data class EditAccount(val accountId: String? = null, val type: String? = null) : Route

    /** FR-ACC-010: an account, its balance and its transactions. */
    @Serializable data class AccountDetail(val accountId: String) : Route

    /** FR-ACC-022, FR-ACC-025: a debit card and its handling fee. */
    @Serializable data class Card(val cardId: String) : Route

    /** What each purchase and cash advance of a credit card costs (FR-ACC-036). */
    @Serializable data class CardPurchases(val accountId: String) : Route
    @Serializable data class ShoppingListDetail(val listId: String) : Route

    /** BR-TRX-016: the history opened from an account detail, filtered by that account until it returns. */
    @Serializable data class AccountHistory(val accountId: String) : Route

    /** FR-NOT-011: the history of the week that starts on [monday] (yyyy-mm-dd), until it returns. */
    @Serializable data class WeekHistory(val monday: String) : Route

    /** FR-CAT-002 to FR-CAT-006: the categories, one category, and its form. */
    @Serializable data object Categories : Route
    @Serializable data class CategoryDetail(val categoryId: String) : Route
    @Serializable data class EditCategory(val categoryId: String? = null, val parentId: String? = null, val type: String? = null) : Route

    /** FR-TAG-001 to FR-TAG-004. */
    @Serializable data object Tags : Route

    /** FR-CPT-001 to FR-CPT-004. */
    @Serializable data object People : Route

    /** FR-PLN-003 to FR-PLN-008: one planned payment, with the question of paying or skipping [occurrenceId] when a reminder was answered (BR-NOT-009), and its form. */
    @Serializable data class PlannedDetail(val planId: String, val occurrenceId: String? = null, val skip: Boolean = false) : Route
    @Serializable data class EditPlanned(val planId: String? = null) : Route

    /** FR-DBT-001 to FR-DBT-007: one debt, a new one of [kind], and the choice of where a borrowing comes from. */
    @Serializable data class DebtDetail(val debtId: String) : Route
    @Serializable data class NewDebt(val kind: String) : Route
    @Serializable data object BorrowChoice : Route

    /** DEC-172: a loan from a bank, owed to it and repaid by installments. */
    @Serializable data object NewBankLoan : Route

    /** FR-BUD-001 to FR-BUD-005, FR-GOL-001 to FR-GOL-005: the form of a new or existing budget or goal. */
    @Serializable data class EditBudget(val budgetId: String? = null) : Route
    @Serializable data class EditGoal(val goalId: String? = null) : Route

    /** FR-GOL-009 to FR-GOL-011, DEC-210: savings challenges between friends. */
    @Serializable data object Challenges : Route

    /** FR-SHR-001 to FR-SHR-007: who is in a shared thing of [kind], what each one put in, and its activity. */
    @Serializable data class SharedPeople(val kind: String, val thingId: String) : Route

    /** FR-GRP-001 to FR-GRP-007: a group, and the form of one of its budgets. */
    @Serializable data class GroupDetail(val groupId: String) : Route
    @Serializable data class EditGroupBudget(val groupId: String, val budgetId: String? = null) : Route

    /** FR-SOC-002: another user's public profile. */
    @Serializable data class UserProfile(val userId: String) : Route
}

/** The sections of the statistics screen, in the order of the side menu (SRC L195). */
@Serializable
enum class StatisticsSection { GAUGES, ADVICE, BALANCE, OUTLOOK, CASH_FLOW, SPENDING, CREDIT, REPORTS, ASSETS }

/** How the back stack changes; Home is always at the bottom (SRC L64: every other screen goes back). */
object Navigation {
    /** A destination of the side menu: Home alone, or Home with the destination on top. */
    fun fromMenu(route: Route): List<Route> = if (route == Route.Home) listOf(Route.Home) else listOf(Route.Home, route)

    /** A screen opened from another one (the notifications bell, a detail): on top of the current stack. */
    fun push(stack: List<Route>, route: Route): List<Route> = if (stack.lastOrNull() == route) stack else stack + route

    /** Back: the top screen leaves; Home stays. */
    fun back(stack: List<Route>): List<Route> = if (stack.size > 1) stack.dropLast(1) else stack

    /** A form that did its work leaves, and with it the screen that only served to choose that form. */
    fun finish(stack: List<Route>): List<Route> = back(stack).let { if (it.last() == Route.BorrowChoice) back(it) else it }
}
