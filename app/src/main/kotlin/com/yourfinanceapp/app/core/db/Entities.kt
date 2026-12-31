package com.yourfinanceapp.app.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardStatement
import com.yourfinanceapp.rules.category.Categories
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PlanTerms
import com.yourfinanceapp.rules.ledger.TransactionType

/** Where a local row stands against the server (ADR-0002). */
enum class SyncState { PENDING, SYNCED, FAILED }

/** State of an outbox command: waiting to be uploaded, or stopped until the user retries or discards it. */
enum class OutboxState { PENDING, FAILED }

@Entity(tableName = "account", indices = [Index("nameKey")])
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Name without letter case or accents (BR-ACC-001). */
    val nameKey: String,
    val description: String,
    val type: String,
    val currency: String,
    val color: String,
    val initialBalanceMinor: Long,
    val balanceMinor: Long,
    val excludedFromStatistics: Boolean = false,
    val minAlertEnabled: Boolean = false,
    val minAlertThresholdMinor: Long? = null,
    val maxAlertEnabled: Boolean = false,
    val maxAlertThresholdMinor: Long? = null,
    val creditLimitMinor: Long? = null,
    /** Percentage as typed, kept as text so it is never a floating point number (ADR-0003). */
    val interestRate: String? = null,
    val rateType: String? = null,
    val termMonths: Int? = null,
    /** DEC-173: a credit card's cash advance rate, decimal text. */
    val cashAdvanceRate: String? = null,
    /** DEC-177: a disabled account is not offered for new movements; it keeps its history. */
    val disabled: Boolean = false,
    /** Highest sequence used by this account's entries. */
    val lastSequence: Long = 0,
    val version: Long = 0,
    val syncState: SyncState = SyncState.PENDING,
    /** The owner of a joint account the user is a member of; null for the user's own accounts (ADR-0027). */
    val ownerId: String? = null,
    /** When the account was created, epoch milliseconds; its chart has no balance before it (FR-ACC-008). */
    val createdAt: Long? = null,
    /** BR-ACC-034: the days a credit card is cut and paid on; both or none. */
    val cutoffDay: Int? = null,
    val paymentDay: Int? = null,
    /** BR-ACC-037: how a credit card charges; read and written as [charging]. */
    val installmentMethod: String? = null,
    val firstInterestFree: Boolean = false,
    val advanceInstallments: Int? = null,
    val abroadInstallments: Int? = null,
    val purchaseInstallments: Int? = null,
    val interestInOne: Boolean = false,
    /** BR-ACC-047: what the user said that the statement of a credit card asks for; read and written as [statement]. */
    val statementOn: String? = null,
    val statementMoreMinor: Long? = null,
    val statementLateMinor: Long? = null,
    val statementOnly: String? = null,
    /** BR-ACC-034: ISO date since when a credit card has its days; null without them, and until it is downloaded. */
    val cycleSince: String? = null,
) {
    /** DEC-195: a disabled account shows in the gray of an inactive streak and keeps its own color for later. */
    val shownColor: String get() = if (disabled) DISABLED_GRAY else color

    val cycle: com.yourfinanceapp.rules.account.CardCycle? get() = com.yourfinanceapp.rules.account.CardCycle.of(cutoffDay, paymentDay)

    val charging: CardCharging get() = CardCharging(PlanMethod.fromCode(installmentMethod), firstInterestFree, advanceInstallments, abroadInstallments, purchaseInstallments, interestInOne)

    val statement: CardStatement? get() = statementOn?.let { CardStatement(java.time.LocalDate.parse(it), Billed(statementMoreMinor ?: 0, statementOnly, statementLateMinor ?: 0)) }

    fun with(statement: CardStatement?): AccountEntity = copy(
        statementOn = statement?.on?.toString(), statementMoreMinor = statement?.billed?.moreInterestMinor, statementLateMinor = statement?.billed?.lateInterestMinor,
        statementOnly = statement?.billed?.interestOnly,
    )

    fun with(charging: CardCharging): AccountEntity = copy(
        installmentMethod = charging.method?.code, firstInterestFree = charging.firstInterestFree, advanceInstallments = charging.advanceInstallments,
        abroadInstallments = charging.abroadInstallments, purchaseInstallments = charging.purchaseInstallments, interestInOne = charging.interestInOne,
    )

    companion object {
        const val DISABLED_GRAY = "#8A8A8A"
    }
}

@Entity(tableName = "category")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val parentId: String?,
    val type: String,
    val name: String?,
    val defaultKey: String?,
    val nature: String = "none",
    val icon: String,
    val visible: Boolean = true,
    val version: Long = 0,
    /** Search key of the name shown in the current language (BR-XCT-012); kept by the DAO writes. */
    val nameKey: String? = null,
    /** BR-CAT-011: it serves for income and expense at once; [type] is then the one it was created for. */
    val bothTypes: Boolean = false,
) {
    /** BR-CAT-011: the type it has in a record of [wanted]: that one when it serves for both, its own otherwise. */
    fun typeIn(wanted: TransactionType): TransactionType = TransactionType.fromCode(Categories.typeIn(wanted.code, type, bothTypes))
}

/** A payer, payee or debt party (FR-CPT-001); [linkedUsername] is the user it links, if any (FR-CPT-005). */
@Entity(tableName = "counterparty")
data class CounterpartyEntity(
    @PrimaryKey val id: String,
    val firstName: String,
    val lastName: String,
    val linkedUsername: String? = null,
    val version: Long = 0,
    /** Search keys (BR-XCT-012); kept by the DAO writes. */
    val firstNameKey: String = "",
    val lastNameKey: String = "",
    /** person or bank (DEC-172); a bank has only [firstName], its name. */
    val kind: String = "person",
    /** DEC-182: false for one used only while recording, kept out of the lists. */
    val saved: Boolean = true,
)

/**
 * A debt with a person (FR-DBT-001, FR-DBT-002). Amounts are in the debt's [currency]; [dueDate] is an
 * ISO date; [createdAt] is the UTC instant in milliseconds of its creation.
 */
@Entity(tableName = "debt")
data class DebtEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val counterpartyId: String,
    val accountId: String,
    val currency: String,
    val principalMinor: Long,
    val outstandingMinor: Long,
    /** Null for a debt without one (BR-DBT-005). */
    val dueDate: String?,
    val status: String,
    val originTransactionId: String?,
    val createdAt: Long,
    val version: Long = 0,
    /** person or bank_loan (DEC-172); a bank loan has its rate, rate type and term. */
    val source: String = "person",
    val interestRate: String? = null,
    val rateType: String? = null,
    val termMonths: Int? = null,
    /** BR-GRP-006: the part of a shared expense this debt is; null on any other debt. */
    val sharedMinor: Long? = null,
    /** Of whoever paid: the expense of theirs it is a part of. */
    val sharedTransactionId: String? = null,
    /** Of whoever owes it: the moment of the expense, and what they spent it on. */
    val sharedAt: Long? = null,
    val sharedCategoryId: String? = null,
    /** BR-DBT-018: what each month costs, in percent of what is owed; null without interest. */
    val monthlyRate: String? = null,
    /** BR-DBT-019: what was forgiven; it is no longer in [outstandingMinor]. */
    val forgivenMinor: Long = 0,
    /** BR-DBT-020: it was owed before the user recorded it, so it has no movement. */
    val existed: Boolean = false,
) {
    /** DEC-172: what the ids of a bank loan's plan come from: its movement or, without one, the debt. */
    val planOrigin: String get() = originTransactionId ?: id
}

/** A repayment or an increase of a debt (FR-DBT-004); [transactionId] is its movement. */
@Entity(tableName = "debt_record")
data class DebtRecordEntity(
    @PrimaryKey val id: String,
    val debtId: String,
    val action: String,
    val accountId: String,
    val amountMinor: Long,
    val accountAmountMinor: Long?,
    val transactionId: String,
    val createdAt: Long,
    val version: Long = 0,
)

/** A previous due date of a debt (FR-DBT-007, BR-DBT-005). */
@Entity(tableName = "debt_due_date_change")
data class DebtDueDateChangeEntity(
    @PrimaryKey val id: String,
    val debtId: String,
    val previousDueDate: String,
    val newDueDate: String,
    val version: Long = 0,
)

@Entity(tableName = "tag")
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    val nameKey: String,
    val color: String,
    val version: Long = 0,
)

@Entity(tableName = "transaction", indices = [Index("accountId"), Index("sourceAccountId"), Index("destinationAccountId"), Index("recordedAt"), Index("happenedAt")])
data class TransactionEntity(
    @PrimaryKey val id: String,
    val type: String,
    val amountMinor: Long,
    val currency: String,
    val accountId: String? = null,
    val sourceAccountId: String? = null,
    val destinationAccountId: String? = null,
    val destinationAmountMinor: Long? = null,
    val effectiveRate: String? = null,
    val categoryId: String? = null,
    val note: String? = null,
    val counterpartyId: String? = null,
    /** Null only on debt movements (BR-DBT-010). */
    val paymentMethod: String?,
    val warrantyMonths: Int? = null,
    val warrantyProduct: String? = null,
    val grossAmountMinor: Long? = null,
    val installments: Int = 1,
    val origin: String = "manual",
    /** What created a transaction that is not manual: for an installment, its occurrence. */
    val originRef: String? = null,
    /** UTC instant in milliseconds; set by the system, never by the user (BR-TRX-007). */
    val recordedAt: Long,
    /** IANA time zone of the device when it was recorded; informational (ADR-0004). */
    val recordedZone: String,
    val localRate: String? = null,
    val deleted: Boolean = false,
    val version: Long = 0,
    val syncState: SyncState = SyncState.PENDING,
    /** Search key of the note (BR-XCT-012); kept by the DAO writes. */
    val noteKey: String? = null,
    /** Order in which this device first stored it: breaks ties of [recordedAt] (BR-TRX-025); kept by the DAO writes. */
    val recordSeq: Long = 0,
    /** Another member of a joint account who recorded it; null for the user's own transactions (BR-ACC-021). */
    val recordedBy: String? = null,
    /** In a joint account, false once its author deleted their data: it reads "Deleted user" (BR-ACC-024). */
    val authorKnown: Boolean = true,
    /** The group the expense is attached to (FR-GRP-005). */
    val groupId: String? = null,
    /** The name of [recordedBy], kept when they leave the joint account (BR-GOL-005). */
    val authorName: String? = null,
    /** DEC-141: a repayment the lender rejected that stayed as an ordinary expense of the user. */
    val rejectedRepayment: Boolean = false,
    /** BR-TRX-027: what the user typed, when it was in another currency than the account's; both or none. */
    val originalAmountMinor: Long? = null,
    val originalCurrency: String? = null,
    /** BR-ACC-029: the installments that a payment ahead replaced, as `PrepaidPlan` writes them. */
    val prepaidPlan: String? = null,
    /** BR-TRX-030: the ISO day it happened, when it was recorded later; null when it is the day of [recordedAt]. */
    val occurredOn: String? = null,
    /** BR-TRX-031: how much of an expense came back; what counts as spent is the rest. */
    val refundedMinor: Long = 0,
    /** BR-TRX-032: the installments of the purchase have no interest. */
    val interestFree: Boolean = false,
    /** BR-TRX-032: paid in one installment, with a month of interest and a plan of its own. */
    val interestInOne: Boolean = false,
    /** BR-TRX-028: the debit card it was paid with, when it is known; it may no longer exist. */
    val debitCardId: String? = null,
    /** DEC-152: when its warranty was set (UTC milliseconds); null when it was with the transaction, or without one. */
    val warrantySetAt: Long? = null,
    /** When it happened, for the history, the statistics and the rates; kept by the DAO writes. [recordedAt] still says which one is the latest. */
    val happenedAt: Long = recordedAt,
)

/** What the statistics and the budgets take of a transaction: they read all of them, and a whole row is three times this (NFR-PERF-001). */
data class CountedTransaction(
    val id: String,
    val type: String,
    val origin: String,
    val happenedAt: Long,
    val amountMinor: Long,
    val refundedMinor: Long,
    val grossAmountMinor: Long?,
    val currency: String,
    val localRate: String?,
    val accountId: String?,
    val categoryId: String?,
    val counterpartyId: String?,
    val installments: Int,
)

@Entity(tableName = "transaction_tag", primaryKeys = ["transactionId", "tagId"])
data class TransactionTagEntity(val transactionId: String, val tagId: String)

/** DEC-190: one operating cost of an income with a gross amount, in the order typed (1 to 20). */
@Entity(tableName = "transaction_operating_cost", primaryKeys = ["transactionId", "position"])
data class TransactionOperatingCostEntity(val transactionId: String, val position: Int, val concept: String, val amountMinor: Long)

/**
 * A planned payment. For now only those an installment plan produces (BR-PLN-011): one per plan, with one
 * occurrence per installment. A row with version 0 exists only on this device.
 */
@Entity(tableName = "planned_payment", indices = [Index("accountId"), Index("installmentPlanId")])
data class PlannedPaymentEntity(
    @PrimaryKey val id: String,
    val type: String,
    val name: String,
    val categoryId: String?,
    val accountId: String,
    val amountMinor: Long,
    val currency: String,
    val paymentMethod: String,
    val frequency: String = "one_time",
    /** ISO date. */
    val paymentDate: String,
    val installmentPlanId: String? = null,
    /** True while the system writes the name (BR-PLN-014); false once the user edited it. */
    val nameAuto: Boolean = false,
    val description: String? = null,
    val counterpartyId: String? = null,
    val reminder: String = "none",
    /** DEC-206: every reminder, earliest first, comma separated; null keeps the single [reminder]. */
    val reminders: String? = null,
    /** DEC-311: the time of its reminders, `HH:mm`; null, the one of its notification type. */
    val remindAt: String? = null,
    /** DEC-311: when the user set its dates, its reminders or their time (UTC milliseconds): what had passed by then does not come. */
    val remindSetAt: Long? = null,
    /** The recurrence, as the columns of the server (`RecurrenceSpec`); null for a one-time planned payment. */
    val recUnit: String? = null,
    val recEvery: Int? = null,
    val recWeekdays: Int? = null,
    val recMonthlyMode: String? = null,
    val recMonthDay: Int? = null,
    val recOrdinal: Int? = null,
    val recWeekday: Int? = null,
    val recEnd: String? = null,
    /** ISO date. */
    val recUntil: String? = null,
    val recCount: Int? = null,
    val version: Long = 0,
    /** FR-PLN-009: equal or per_person on a shared fixed expense; null on any other planned payment. */
    val split: String? = null,
    /** BR-PLN-015: member id to amount, as JSON, when [split] is per_person. */
    val perPerson: String? = null,
    /** The owner of a shared fixed expense the user is a member of; null for the user's own (BR-PLN-017). */
    val ownerId: String? = null,
    /** Of an installment plan, the monthly rate and the method it was made with (BR-ACC-029); null until they are downloaded. */
    val planRate: String? = null,
    val planMethod: String? = null,
    val planFirstInterestFree: Boolean = false,
    /** Of an installment plan, the ISO date on which something was put in installments and how much (BR-ACC-038); null until they are downloaded. */
    val planStartOn: String? = null,
    val planPrincipalMinor: Long? = null,
    /** BR-ACC-030: the card it is the handling fee of; null for any other planned payment. */
    val cardId: String? = null,
    /** BR-PLN-019: where a planned transfer goes; [accountId] is where it leaves from. */
    val destinationAccountId: String? = null,
    /** BR-TRX-028: the debit card it is paid with. */
    val debitCardId: String? = null,
) {
    /** How its plan is charged (BR-ACC-013, BR-ACC-014); null for any other planned payment, and until it is downloaded. */
    val terms: PlanTerms? get() = PlanMethod.fromCode(planMethod)?.let { method -> planRate?.let { PlanTerms(java.math.BigDecimal(it), method, planFirstInterestFree) } }
}

@Entity(tableName = "planned_payment_tag", primaryKeys = ["plannedPaymentId", "tagId"])
data class PlannedPaymentTagEntity(val plannedPaymentId: String, val tagId: String)

/** One due date of a planned payment; an installment carries its principal and interest. */
@Entity(tableName = "occurrence", indices = [Index("plannedPaymentId")])
data class OccurrenceEntity(
    @PrimaryKey val id: String,
    val plannedPaymentId: String,
    /** ISO date. */
    val dueDate: String,
    val state: String = "pending",
    val transactionId: String? = null,
    val principalMinor: Long? = null,
    val interestMinor: Long? = null,
    /** Planned currency per unit of the paying account's currency, when they differ (BR-PLN-010). */
    val effectiveRate: String? = null,
    val version: Long = 0,
    /** BR-DBT-021: the insurance paid with an installment of a bank loan. */
    val insuranceMinor: Long = 0,
) {
    /** What an installment costs: principal, interest and insurance; null for any other occurrence. */
    val installmentMinor: Long? get() = principalMinor?.let { it + (interestMinor ?: 0) + insuranceMinor }

    /** BR-PLN-020: what it is for: an installment, its own amount; any other occurrence, that of its [payment]. */
    fun amountMinor(payment: PlannedPaymentEntity): Long = installmentMinor ?: payment.amountMinor
}

/** One account's view of a transaction, in recording order (BR-TRX-009). */
@Entity(tableName = "account_entry", primaryKeys = ["accountId", "sequence"], indices = [Index("transactionId")])
data class AccountEntryEntity(
    val accountId: String,
    val sequence: Long,
    val transactionId: String,
    val deltaMinor: Long,
    val balanceAfterMinor: Long,
    val recordedAt: Long,
    val deleted: Boolean = false,
    /** Download round that last brought this entry from the server; 0 for an entry only this device has. */
    val generation: Int = 0,
)

/** A change waiting to be uploaded, in the order the user made it (BR-XCT-005). */
@Entity(tableName = "outbox", indices = [Index("commandId", unique = true), Index("entityId")])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val position: Long = 0,
    val commandId: String,
    val type: String,
    /** Id of the row the command changes; rows with pending commands are not overwritten by downloads. */
    val entityId: String,
    /** The command payload as JSON, exactly as it is sent. */
    val payload: String,
    val recordedAt: Long,
    val recordedZone: String,
    val attempts: Int = 0,
    val state: OutboxState = OutboxState.PENDING,
    /** Rule id and message key of a rejection, or the technical reason after the last retry. */
    val failureRuleId: String? = null,
    val failureMessageKey: String? = null,
)

/** Single row: change-feed cursor and the measurements of the server clock offset (ADR-0004). */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,
    val cursor: Long = 0,
    /** Last offsets `server − device` in milliseconds, oldest first, separated by commas. */
    val offsetSamples: String = "",
    /** Set when a rejected change was discarded: the device reloads everything once the outbox is empty. */
    val resyncNeeded: Boolean = false,
    /** Number of the current download round (see [AccountEntryEntity.generation]). */
    val generation: Int = 1,
    /** Rows and deletions of the first download: how many there are, 0 while it is not known, and how many are here (DEC-322). */
    val total: Long = 0,
    val received: Long = 0,
    /** The data of the account arrived whole once; until then this phone has only a part of it (DEC-322). */
    val complete: Boolean = false,
) {
    /** DEC-322: how much of the first download is here, from 0 to 1 and never the whole of it; null before its first rows and once it is complete. */
    fun arriving(): Float? = when {
        complete || cursor == 0L -> null
        total == 0L -> 0f
        else -> (received.toFloat() / total).coerceIn(0f, ALMOST)
    }

    private companion object {
        /** What is left when every row is here: the rates, and the names in the language of the app. */
        const val ALMOST = 0.99f
    }
}

/**
 * How much of the first download the app tells of an account it knows already; null once it is complete. The account and how much
 * has come are stored together and read one after the other: until the second is read too, it is nothing and not all of it.
 */
fun SyncStateEntity?.telling(): Float? = if (this?.complete == true) null else this?.arriving() ?: 0f

/** A currency the app offers (BR-CUR-003); [owned] marks the user's currencies and [isLocal] the local one. */
@Entity(tableName = "currency")
data class CurrencyEntity(
    @PrimaryKey val code: String,
    val symbol: String,
    val nameEn: String,
    val nameEs: String,
    val hasRates: Boolean,
    val owned: Boolean,
    val isLocal: Boolean,
)

/** A stored rate (FR-CUR-004): units of [currency] per 1 USD on [rateDate], kept for offline conversions. */
@Entity(tableName = "exchange_rate", primaryKeys = ["rateDate", "currency"], indices = [Index("currency", "rateDate")])
data class ExchangeRateEntity(
    val rateDate: String,
    val currency: String,
    /** Decimal text, never a binary floating-point number. */
    val unitsPerUsd: String,
    val source: String,
    /** When the server fetched it from the provider, epoch milliseconds (DEC-200); null for rates kept before. */
    val fetchedAt: Long? = null,
)

/** An inbox entry (FR-NOT-001), written by the server in the user's language. */
@Entity(tableName = "notification", indices = [Index("createdAt")])
data class NotificationEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    val body: String,
    val targetType: String? = null,
    val targetId: String? = null,
    val read: Boolean = false,
    val createdAt: Long,
    val version: Long = 0,
)

/** A notification type with its state and, for a scheduled type, its time `HH:mm` (BR-NOT-001, BR-NOT-005, BR-NOT-006). */
@Entity(tableName = "notification_preference")
data class NotificationPreferenceEntity(
    @PrimaryKey val type: String,
    val enabled: Boolean,
    val reminderTime: String? = null,
    val position: Int,
    /** DEC-204: for warranties, the days before expiry of each reminder, comma separated; null is 30. */
    val reminderDays: String? = null,
)

/** What an account got from a transaction, and when it happened (BR-TRX-030). */
data class DatedEntry(val transactionId: String, val sequence: Long, val deltaMinor: Long, val happenedAt: Long)

/** A category used by a transaction at [recordedAt] (BR-CAT-005). */
data class CategoryUseRow(val categoryId: String, val recordedAt: Long)

/**
 * The user's preferences (BR-AUT-010): one row, from the profile on the server, changed here first and
 * uploaded with `UpdatePreferences`. Defaults are those of a new user.
 */
@Entity(tableName = "preferences")
data class PreferencesEntity(
    @PrimaryKey val id: Int = 0,
    val language: String = "en",
    val theme: String = "neutral",
    val appearanceMode: String = "automatic",
    val hideAmounts: Boolean = false,
    val numberFormat: String = "comma_dot",
    val monthStartDay: Int = 1,
    val emailOptOut: Boolean = false,
    val version: Long = 0,
    /** DEC-160: white text on the feminine theme's colors. */
    val whiteText: Boolean = false,
    /** ADR-0034: the app's sounds, on by default. */
    val soundsEnabled: Boolean = true,
    /** DEC-161: the colors of the feminine icons in dark mode. */
    val darkIconColors: String = "orchid_lavender",
    /** DEC-237: up to how much an expense is small for the user, in the currency they chose it in; null, the suggested limit. */
    val smallExpenseMinor: Long? = null,
    val smallExpenseCurrency: String? = null,
)

/** The signed-in user's profile (FR-AUT-008 to FR-AUT-014); one row, from the change feed. */
@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey val id: Int = 0,
    val userId: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val email: String,
    val country: String,
    val profileIcon: String,
    /** Null when there is no photo; a new number when the photo changed on any device (ADR-0020). */
    val photoVersion: Int?,
    val version: Long = 0,
)


/**
 * A friend (FR-SOC-004): the friendship row of the server with the friend's public fields only (BR-SOC-002).
 * The device never holds another user's email, country or money.
 */
@Entity(tableName = "friend", indices = [Index(value = ["userId"], unique = true)])
data class FriendEntity(
    @PrimaryKey val friendshipId: String,
    val userId: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val profileIcon: String,
    val photoVersion: Int?,
    /** UTC milliseconds of the friendship. */
    val since: Long,
    val version: Long = 0,
)

/**
 * A friend request the user sent ([incoming] false) or received (FR-SOC-003, FR-SOC-004). State: pending,
 * accepted, cancelled, declined (only on the receiver's side) or closed (a decline, as the sender sees it).
 */
@Entity(tableName = "friend_request")
data class FriendRequestEntity(
    @PrimaryKey val id: String,
    val incoming: Boolean,
    val userId: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val profileIcon: String,
    val photoVersion: Int?,
    val state: String,
    val createdAt: Long,
    val version: Long = 0,
)

/** A user the profile blocked (FR-SOC-006), with the public fields needed to unblock them. */
@Entity(tableName = "blocked_user", indices = [Index(value = ["userId"], unique = true)])
data class BlockedUserEntity(
    @PrimaryKey val blockId: String,
    val userId: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val profileIcon: String,
    val photoVersion: Int?,
    val version: Long = 0,
)

/**
 * A person in a shared thing (ADR-0030, BR-SHR-001): [kind] is list, group, account, goal or shared_plan;
 * [role] owner or member. Public fields only (BR-SOC-002).
 */
@Entity(tableName = "membership", indices = [Index(value = ["kind", "thingId"]), Index(value = ["userId"])])
data class MembershipEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val thingId: String,
    val userId: String,
    val role: String,
    /** UTC milliseconds; orders the succession (BR-SHR-004). */
    val joinedAt: Long,
    val username: String,
    val firstName: String,
    val lastName: String,
    val profileIcon: String,
    val photoVersion: Int?,
    val version: Long = 0,
)

/**
 * An invitation to a shared thing (FR-SHR-001, FR-SHR-002): received by the user ([incoming]), sent by the
 * user, or sent by the owner of a thing the user is a member of. The other person's public fields, and the
 * thing's name, which an invitee cannot read anywhere else. State: pending, accepted, declined, cancelled.
 */
@Entity(tableName = "invitation", indices = [Index(value = ["kind", "thingId"])])
data class InvitationEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val thingId: String,
    val thingName: String?,
    val incoming: Boolean,
    val inviterId: String,
    val inviteeId: String,
    val otherUserId: String,
    val otherUsername: String,
    val otherFirstName: String,
    val otherLastName: String,
    val otherProfileIcon: String,
    val otherPhotoVersion: Int?,
    val state: String,
    val createdAt: Long,
    val version: Long = 0,
)
