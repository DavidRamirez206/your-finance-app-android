package com.yourfinanceapp.app.ui.planned

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.planned.domain.NextReminder
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.ui.transactions.methods
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.Money
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The recurrence as the dialog of UI-PLN-001 fills it; [spec] is what the rules receive (BR-PLN-004, BR-PLN-005). */
class RecurrenceDraft {
    var unit by mutableStateOf("month")
    var every by mutableStateOf(1)
    val weekdays = mutableStateListOf<DayOfWeek>()
    var monthlyMode by mutableStateOf("by_day")
    var monthDay by mutableStateOf(1)
    var ordinal by mutableStateOf(1)
    var weekday by mutableStateOf(DayOfWeek.MONDAY)
    var end by mutableStateOf("never")
    var untilDate by mutableStateOf<LocalDate?>(null)
    var count by mutableStateOf(12)

    /** Some months have no day 29, 30 or 31: the user is told (BR-PLN-005). */
    val warnsShortMonths: Boolean get() = unit == "month" && monthlyMode == "by_day" && monthDay > 28

    fun spec(): RecurrenceSpec = RecurrenceSpec(
        unit = unit, every = every,
        weekdays = if (unit == "week") RecurrenceSpec.mask(weekdays) else null,
        monthlyMode = if (unit == "month") monthlyMode else null,
        monthDay = if (unit == "month" && monthlyMode == "by_day") monthDay else null,
        ordinal = if (unit == "month" && monthlyMode == "by_ordinal_weekday") ordinal else null,
        weekday = if (unit == "month" && monthlyMode == "by_ordinal_weekday") RecurrenceSpec.code(weekday) else null,
        end = end, untilDate = if (end == "until_date") untilDate else null, count = if (end == "after_count") count else null,
    )

    fun fill(spec: RecurrenceSpec) {
        unit = spec.unit; every = spec.every
        weekdays.clear(); spec.weekdays?.let { weekdays.addAll(RecurrenceSpec.days(it).sortedBy { d -> RecurrenceSpec.code(d) }) }
        monthlyMode = spec.monthlyMode ?: "by_day"; spec.monthDay?.let { monthDay = it }; spec.ordinal?.let { ordinal = it }
        spec.weekday?.let { weekday = RecurrenceSpec.day(it) }
        end = spec.end; untilDate = spec.untilDate; spec.count?.let { count = it }
        started = true
    }

    /** Whether it already has its days: from the payment date, from the user or from the payment being edited. */
    var started by mutableStateOf(false)
        private set

    /** A new monthly recurrence starts on the payment date's day, a weekly one on its weekday. */
    fun startOn(date: LocalDate) {
        if (started) return
        started = true
        monthDay = date.dayOfMonth; weekday = date.dayOfWeek; ordinal = nth(date)
        if (weekdays.isEmpty()) weekdays.add(date.dayOfWeek)
    }

    /** BR-PLN-004: the days that were those of the payment date [old] go with it to [new]; the ones the user chose stay. */
    fun follow(old: LocalDate, new: LocalDate) {
        if (!started) return
        if (monthDay == old.dayOfMonth) monthDay = new.dayOfMonth
        if (weekday == old.dayOfWeek && ordinal == nth(old)) { weekday = new.dayOfWeek; ordinal = nth(new) }
        if (weekdays.toList() == listOf(old.dayOfWeek)) { weekdays.clear(); weekdays.add(new.dayOfWeek) }
    }

    /** The first, second, third or fourth of its weekday in the month; the fifth goes with the fourth. */
    private fun nth(date: LocalDate): Int = minOf(4, (date.dayOfMonth - 1) / 7 + 1)
}

private const val SAME_DAY = "same_day"

/** A planned payment as the form of UI-PLN-001 fills it; the amount is typed in the user's number format. */
class PlannedForm(private val format: NumberFormat) {
    var id by mutableStateOf<String?>(null)
    var type by mutableStateOf(TransactionType.EXPENSE)
    var name by mutableStateOf("")
    var description by mutableStateOf("")
    var amount by mutableStateOf("")

    /** BR-PLN-010: the currency chosen for the amount; null plans it in the account's. */
    var typedIn by mutableStateOf<String?>(null)
    var accountId by mutableStateOf<String?>(null)
    var categoryId by mutableStateOf<String?>(null)
    /** BR-PLN-019: where a planned transfer goes. */
    var destinationId by mutableStateOf<String?>(null)
    val transfer: Boolean get() = type == TransactionType.TRANSFER
    val payment = com.yourfinanceapp.app.ui.transactions.MethodChoice()
    var method: PaymentMethod? by payment::method
    /** The account and the method of the payment being edited, which it can go on with while it stays in that account. */
    private var stored by mutableStateOf<Pair<String, PaymentMethod?>?>(null)
    var personId by mutableStateOf<String?>(null)
    val tagIds = mutableStateListOf<String>()
    var paymentDate by mutableStateOf(LocalDate.now())
    var reminder by mutableStateOf(SAME_DAY)
    /** DEC-206: the chosen reminders, up to three; empty is none. A new payment comes with one on its day (DEC-259). */
    val reminders = mutableStateListOf(SAME_DAY)

    /** DEC-311: the time of its reminders; null, the one of planned payments in the notification settings. */
    var remindAt by mutableStateOf<LocalTime?>(null)

    /** When it would remind next with what is written; null when none would come. [general] is the time without one of its own. */
    fun nextReminder(general: LocalTime, now: Instant, zone: ZoneId): Instant? =
        NextReminder.of(reminders, paymentDate, if (recurring) recurrence.spec() else null, remindAt ?: general, now, zone)

    /** DEC-206: a reminder is added or removed; a fourth is not taken. Returns false when it was not taken. */
    fun toggleReminder(code: String): Boolean {
        if (code == "none") { reminders.clear(); return true }
        if (code in reminders) { reminders.remove(code); return true }
        if (reminders.size >= com.yourfinanceapp.rules.notification.PlannedReminders.MAX) return false
        reminders.add(code)
        return true
    }
    var recurring by mutableStateOf(false)
    val recurrence = RecurrenceDraft()

    /** The payment date, which the recurrence goes with. */
    fun payOn(date: LocalDate) { recurrence.follow(paymentDate, date); paymentDate = date }

    /** FR-PLN-009: how the expense is split among the members of a joint account; null while it is only the user's. */
    var split by mutableStateOf<PlanSplit?>(null)
    /** What each member puts when the split is per person, as typed. */
    val perPerson = mutableStateMapOf<String, String>()
    /** BR-PLN-017: it is already shared, so it stays shared and on its account. */
    var wasShared by mutableStateOf(false)
        private set

    /** Only the owner of a joint account shares an expense charged to it. */
    fun canSplit(options: TransactionOptions): Boolean =
        type == TransactionType.EXPENSE && (wasShared || (id == null && options.accounts.firstOrNull { it.id == accountId }?.let { it.joint && it.mine } == true))

    /** An expense split among the members of a joint account is in the account's currency (FR-PLN-009). */
    fun choosesCurrency(options: TransactionOptions): Boolean = !transfer && !(split != null && canSplit(options))

    /** The currency of the amount: the chosen one or the account's; null until there is either. */
    fun currency(options: TransactionOptions): String? = typedIn?.takeIf { choosesCurrency(options) } ?: options.accounts.firstOrNull { it.id == accountId }?.currency

    fun typeIn(currency: String, options: TransactionOptions) { typedIn = currency.takeIf { it != options.accounts.firstOrNull { a -> a.id == accountId }?.currency } }

    private fun account(options: TransactionOptions) = options.accounts.firstOrNull { it.id == accountId }

    /** How it can be paid from the chosen account (DEC-178, DEC-235). */
    fun methods(options: TransactionOptions): List<PaymentMethod> = account(options).methods(type, stored?.takeIf { it.first == accountId }?.second)

    fun followAccount(options: TransactionOptions) { account(options)?.let { payment.follow(methods(options), it.suggestedMethod(type)); payment.followCards(it.debitCards, options.last[type]?.takeIf { last -> last.accountId == it.id }?.debitCardId) } }

    /** BR-PLN-019: a transfer leaves from an account with money of the user and arrives at another one. */
    fun sources(options: TransactionOptions) = if (transfer) options.accounts.filter { !it.type.isDebt } else options.accounts
    fun destinations(options: TransactionOptions) = options.accounts.filter { it.id != accountId }

    /** Income, expense or transfer; a category that does not serve for it no longer applies (BR-CAT-008, BR-CAT-011). */
    fun choose(next: TransactionType, options: TransactionOptions) {
        if (next == type) return
        type = next
        if (transfer) { personId = null; split = null; if (sources(options).none { it.id == accountId }) accountId = sources(options).firstOrNull()?.id } else destinationId = null
        if (options.categories.firstOrNull { it.id == categoryId }?.serves(next) != true) categoryId = null
        if (method != null && !method!!.allowedFor(next)) method = null
    }

    fun fill(p: PlannedPaymentEntity, tags: List<String>) {
        id = p.id; type = TransactionType.fromCode(p.type); name = p.name; description = p.description.orEmpty()
        amount = format.format(p.amountMinor).replace(format.thousands.toString(), ""); accountId = p.accountId; destinationId = p.destinationAccountId; typedIn = p.currency; categoryId = p.categoryId
        method = PaymentMethod.entries.firstOrNull { it.code == p.paymentMethod }; stored = p.accountId to method; payment.cardId = p.debitCardId; personId = p.counterpartyId
        tagIds.clear(); tagIds.addAll(tags); paymentDate = LocalDate.parse(p.paymentDate); reminder = p.reminder
        reminders.clear(); reminders.addAll(p.reminders?.split(',')?.filter { it.isNotEmpty() } ?: listOf(p.reminder).filter { it != "none" })
        remindAt = p.remindAt?.let(LocalTime::parse)
        recurring = p.recUnit != null
        split = PlanSplit.of(p.split); wasShared = split != null
        perPerson.clear()
        p.perPerson?.let { json -> Json.parseToJsonElement(json).jsonObject.forEach { (user, minor) -> perPerson[user] = format.format(minor.jsonPrimitive.long).replace(format.thousands.toString(), "") } }
        if (p.recUnit != null) recurrence.fill(RecurrenceSpec(p.recUnit, p.recEvery ?: 1, p.recWeekdays, p.recMonthlyMode, p.recMonthDay, p.recOrdinal, p.recWeekday,
            p.recEnd ?: "never", p.recUntil?.let(LocalDate::parse), p.recCount))
    }

    /** The input, or the first thing that is missing or malformed; every rule is checked by the use case. */
    fun input(options: TransactionOptions): RuleResult<PlannedPaymentInput> {
        val value = format.parse(amount)
        if (value == null || value.scale() > Money.DECIMALS) return RuleResult.rejected("BR-XCT-001", "amount")
        val account = options.accounts.firstOrNull { it.id == accountId } ?: return RuleResult.rejected("BR-TRX-002", "the account is required")
        val shared = split?.takeIf { canSplit(options) }
        val each = if (shared != PlanSplit.PER_PERSON) null else perPerson.filterValues { it.isNotBlank() }.mapValues { (_, typed) ->
            format.parse(typed)?.takeIf { it.scale() <= Money.DECIMALS }?.let(Money::toMinor) ?: return RuleResult.rejected("BR-XCT-001", "amount")
        }
        val category = if (transfer) null else categoryId ?: return RuleResult.rejected("BR-TRX-002", "the category is required")
        val destination = if (transfer) destinationId ?: return RuleResult.rejected("BR-TRX-002", "source and destination accounts are required") else null
        // BR-TRX-028: with several debit cards, which one.
        if (id == null && !transfer && payment.lacksCard(account)) return RuleResult.rejected("BR-TRX-028", "card")
        return RuleResult.ok(
            PlannedPaymentInput(
                id = id ?: java.util.UUID.randomUUID().toString(), type = type, name = name.trim(), description = description.trim().ifEmpty { null },
                categoryId = category, accountId = account.id, amountMinor = Money.toMinor(value), currency = currency(options)!!,
                paymentMethod = method.takeUnless { transfer }, debitCardId = payment.card().takeUnless { transfer }, counterpartyId = personId, destinationAccountId = destination, tagIds = tagIds.toList(), paymentDate = paymentDate, reminder = reminder,
                recurrence = if (recurring) recurrence.spec() else null, reminders = reminders.toList(), remindAt = remindAt.takeIf { reminders.isNotEmpty() },
                split = shared, perPerson = each,
            ),
        )
    }
}
