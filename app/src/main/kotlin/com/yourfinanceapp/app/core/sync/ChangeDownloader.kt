package com.yourfinanceapp.app.core.sync

import com.yourfinanceapp.rules.settings.DarkIconColors
import com.yourfinanceapp.app.core.db.HomeLayoutEntity
import com.yourfinanceapp.app.core.db.CreditLimitChangeEntity
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.core.db.upsertTransaction
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.db.upsert
import android.util.Log
import java.time.format.DateTimeParseException
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AccountEntryEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.BlockedUserEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.FriendRequestEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.MembershipEntity
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.auth.ProfileEditor
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.CardEntity
import com.yourfinanceapp.app.core.db.PocketEntity
import com.yourfinanceapp.app.core.db.PocketMoveEntity
import com.yourfinanceapp.app.core.db.remove
import com.yourfinanceapp.app.core.db.removeOf
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.DebtDueDateChangeEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtRecordEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentTagEntity
import com.yourfinanceapp.app.core.db.SyncState
import com.yourfinanceapp.app.core.db.SyncStateEntity
import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.core.db.TransactionTagEntity
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.rules.text.TextKey
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime

/** A row of the server created or changed after the cursor; [row] has the columns of its table. */
data class RemoteChange(val table: String, val version: Long, val row: JsonObject)

data class RemoteTombstone(val table: String, val id: String, val version: Long)

data class ChangePage(
    val changes: List<RemoteChange>, val tombstones: List<RemoteTombstone>, val cursor: Long, val more: Boolean,
    /** How many rows and deletions come after this page, when it was asked for. */
    val remaining: Long? = null,
) {
    val items: Int get() = changes.size + tombstones.size
}

/** `GET /v1/changes?since=<cursor>`; null when the server could not be reached. */
fun interface ChangeFeedApi {
    /** The page after [since]; null when the server could not be reached. Throws [NobodyEntered]. */
    suspend fun changes(since: Long): ChangePage?
}

/** Nobody has entered the app: there is no session, or the email is still to be verified or the profile to be finished (BR-AUT-006). */
class NobodyEntered : Exception()

/** What a download ended in. */
enum class Download {
    /** The device has everything the server had. */
    DONE,

    /** The server could not be reached: it is tried again later. */
    LATER,

    /** Nobody has entered, so there is nothing to bring: entering starts a sync. */
    NOBODY,
}

class HttpChangeFeedApi(private val api: ApiClient) : ChangeFeedApi {
    override suspend fun changes(since: Long): ChangePage? {
        // From the start, how many there are in all is asked too: the first download tells the user how much is here (DEC-322).
        val answer = api.get("/v1/changes?since=$since&limit=$PAGE" + if (since == 0L) "&count=true" else "")
        if (answer.code == ApiAnswer.SIGNED_OUT || answer.code == 403 && NOT_YET.any { it in answer.body }) throw NobodyEntered()
        if (answer.code != 200) return null
        return try {
            val page = Json.parseToJsonElement(answer.body).jsonObject
            ChangePage(
                changes = page.getValue("changes").jsonArray.map { it.jsonObject }.map {
                    RemoteChange(it.getValue("table").jsonPrimitive.content, it.getValue("version").jsonPrimitive.content.toLong(), it.getValue("row").jsonObject)
                },
                tombstones = page.getValue("tombstones").jsonArray.map { it.jsonObject }.map {
                    RemoteTombstone(it.getValue("table").jsonPrimitive.content, it.getValue("id").jsonPrimitive.content, it.getValue("version").jsonPrimitive.content.toLong())
                },
                cursor = page.getValue("cursor").jsonPrimitive.content.toLong(),
                more = page.getValue("more").jsonPrimitive.content.toBoolean(),
                remaining = page["remaining"]?.jsonPrimitive?.longOrNull,
            )
        } catch (e: RuntimeException) {
            null
        }
    }

    private companion object {
        /** The most the server gives at once: a long download is a few answers, not many. */
        const val PAGE = 1_000

        /** The refusals of the server to somebody who has not finished entering. Any other one may pass. */
        val NOT_YET = listOf("\"profile_required\"", "\"email_not_verified\"")
    }
}

/**
 * Brings the server's changes into the device database (ADR-0002). A row with a change of its own still
 * waiting in the outbox is left as the user has it: it comes again when that change is accepted. After
 * the user discards a rejected change, and once nothing is waiting, everything is downloaded again and
 * whatever only this device had is removed.
 *
 * One download at a time. Each page is asked for while the one before is written, so a long download, such as the first one
 * on a phone, waits for the network or for the writing and not for both (NFR-PERF-006).
 */
class ChangeDownloader(private val db: AppDatabase, private val api: ChangeFeedApi) {
    private val shared = SharedChanges(db)
    private val one = Mutex()

    /** DEC-322: nothing of the account has arrived whole on this phone yet. */
    suspend fun isFirst(): Boolean = db.sync().get()?.complete != true

    /** The data of the account is here, whole: from now on the app shows it. */
    suspend fun arrived() = db.sync().arrived()

    /** True when the device has everything the server had. */
    suspend fun download(): Boolean = bring() == Download.DONE

    suspend fun bring(): Download = one.withLock {
        try {
            if (everything()) Download.DONE else Download.LATER
        } catch (e: NobodyEntered) {
            Download.NOBODY
        }
    }

    private suspend fun everything(): Boolean {
        val reloading = db.withTransaction {
            val state = db.sync().get() ?: SyncStateEntity()
            val reload = state.resyncNeeded && db.outbox().count() == 0
            if (reload) {
                db.reload().nothingWaits()
                db.sync().save(state.copy(cursor = 0, generation = state.generation + 1))
            }
            reload
        }
        if (!pages()) return false
        db.sharing().deleteMembersOfUnshared()
        db.ledger().orderSameInstant()
        if (reloading) {
            db.withTransaction {
                // If the user changed something meanwhile, the clean-up waits for the next quiet moment.
                if (db.outbox().count() > 0) return@withTransaction
                val state = db.sync().get() ?: SyncStateEntity()
                db.ledger().deleteStaleEntries(state.generation)
                db.reload().deleteOnlyHere()
                db.sync().save(state.copy(resyncNeeded = false))
            }
        }
        return true
    }

    /** Every page the server has after the cursor; false when one did not come. What was written stays, and the next download goes on from it. */
    private suspend fun pages(): Boolean = coroutineScope {
        var page = api.changes(db.sync().get()?.cursor ?: 0) ?: return@coroutineScope false
        do {
            val current = page
            val next = if (current.more) async { api.changes(current.cursor) } else null
            db.withTransaction {
                val state = db.sync().get() ?: SyncStateEntity()
                apply(current, state.generation)
                db.sync().save((db.sync().get() ?: state).after(current))
            }
            if (next != null) page = next.await() ?: return@coroutineScope false
        } while (next != null)
        true
    }

    private fun SyncStateEntity.after(page: ChangePage): SyncStateEntity {
        if (complete) return copy(cursor = page.cursor)
        val items = page.items.toLong()
        return copy(cursor = page.cursor, received = received + items, total = page.remaining?.let { received + items + it } ?: total)
    }

    private suspend fun apply(page: ChangePage, generation: Int) {
        val busy = db.outbox().all().map { it.entityId }.toSet()
        val ledger = db.ledger()
        val plans = db.plans()
        // Their balance holds changes the server has not seen: it comes again when those are accepted.
        val waiting = ledger.accountsWithWaitingChanges().toSet()
        val waitingPockets = db.pockets().withWaitingIncomes().toSet() + busy
        val waitingDebts = db.debts().debtsWithWaitingMovements().toSet() + busy
        // In version order, rows and deletions together: a row deleted and created again with the same id stays.
        val steps = page.changes.map { it.version to it as Any } + page.tombstones.map { it.version to it as Any }
        for ((_, step) in steps.sortedBy { it.first }) {
            if (step is RemoteTombstone) {
                remove(step, busy)
                continue
            }
            val change = step as RemoteChange
            val row = change.row
            // A row this version of the app cannot read (a field missing or of another shape, for example from a
            // newer server) is skipped and logged, so one row never stops every later download. The database
            // constraints still stop the page, which is then tried again.
            try {
                // Shared things, and what a group only shows, are kept apart from the ledger.
                if (shared.apply(change, busy)) continue
                when (change.table) {
                    "category" -> ledger.upsertCategory(
                        CategoryEntity(
                            id = row.text("id")!!, parentId = row.text("parent_id"), type = row.text("type")!!, name = row.text("name"),
                            defaultKey = row.text("default_key"), nature = row.text("nature") ?: "none", icon = row.text("icon")!!,
                            visible = row.flag("visible"), version = change.version, bothTypes = row.flag("both_types"),
                        ),
                    )
                    "counterparty" -> db.counterparties().upsert(
                        CounterpartyEntity(row.text("id")!!, row.text("first_name")!!, row.text("last_name")!!, row.text("linked_username"), change.version, kind = row.text("kind") ?: "person", saved = row.text("saved") != "false"),
                    )
                    "debt" -> {
                        val id = row.text("id")!!
                        // Bank borrowing has no debt record on the device (BR-DBT-011).
                        val counterparty = row.text("counterparty_id") ?: continue
                        if (id in waitingDebts) continue
                        db.debts().upsert(
                            DebtEntity(
                                id = id, kind = row.text("kind")!!, counterpartyId = counterparty, accountId = row.text("account_id")!!,
                                currency = row.text("currency")!!.trim(), principalMinor = row.number("principal_minor")!!,
                                outstandingMinor = row.number("outstanding_minor")!!, dueDate = row.text("due_date"), status = row.text("status")!!,
                                originTransactionId = row.text("origin_transaction_id"), createdAt = row.instant("created_at"), version = change.version,
                                source = row.text("source") ?: "person", interestRate = row.text("interest_rate"), rateType = row.text("rate_type"),
                                termMonths = row.number("term_months")?.toInt(),
                                sharedMinor = row.number("shared_minor"), sharedTransactionId = row.text("shared_transaction_id"),
                                sharedAt = row.text("shared_at")?.let { row.instant("shared_at") }, sharedCategoryId = row.text("shared_category_id"),
                                monthlyRate = row.text("monthly_rate"), forgivenMinor = row.number("forgiven_minor") ?: 0, existed = row.flag("existed"),
                            ),
                        )
                    }
                    "debt_record" -> {
                        val debtId = row.text("debt_id")!!
                        if (debtId in waitingDebts || row.text("transaction_id") in busy) continue
                        db.debts().upsertRecord(
                            DebtRecordEntity(
                                id = row.text("id")!!, debtId = debtId, action = row.text("action")!!, accountId = row.text("account_id")!!,
                                amountMinor = row.number("amount_minor")!!, accountAmountMinor = row.number("account_amount_minor"),
                                transactionId = row.text("transaction_id")!!, createdAt = row.instant("created_at"), version = change.version,
                            ),
                        )
                    }
                    "credit_limit_change" -> db.creditLimits().upsert(
                        CreditLimitChangeEntity(row.text("id")!!, row.text("account_id")!!, row.number("limit_minor")!!, row.instant("effective_at"), change.version),
                    )
                    "debt_due_date_change" -> {
                        val moved = DebtDueDateChangeEntity(row.text("id")!!, row.text("debt_id")!!, row.text("previous_due_date")!!, row.text("new_due_date")!!, change.version)
                        db.debts().deleteUnsyncedDueDateChange(moved.debtId, moved.newDueDate)
                        db.debts().upsertDueDateChange(moved)
                    }
                    "tag" -> ledger.upsertTag(TagEntity(row.text("id")!!, row.text("name")!!, TextKey.of(row.text("name")!!), row.text("color")!!, change.version))
                    "account" -> {
                        val id = row.text("id")!!
                        if (id in busy) continue
                        val local = ledger.account(id).takeIf { id in waiting }
                        ledger.upsertAccount(
                            AccountEntity(
                                id = id, name = row.text("name")!!, nameKey = TextKey.of(row.text("name")!!), description = row.text("description").orEmpty(),
                                type = row.text("type")!!, currency = row.text("currency")!!.trim(), color = row.text("color")!!,
                                initialBalanceMinor = row.number("initial_balance_minor")!!, balanceMinor = local?.balanceMinor ?: row.number("balance_minor")!!,
                                excludedFromStatistics = row.flag("excluded_from_statistics"), minAlertEnabled = row.flag("min_alert_enabled"),
                                minAlertThresholdMinor = row.number("min_alert_threshold_minor"), maxAlertEnabled = row.flag("max_alert_enabled"),
                                maxAlertThresholdMinor = row.number("max_alert_threshold_minor"), creditLimitMinor = row.number("credit_limit_minor"),
                                interestRate = row.text("interest_rate"), rateType = row.text("rate_type"), termMonths = row.number("term_months")?.toInt(),
                                cashAdvanceRate = row.text("cash_advance_rate"), cutoffDay = row.number("cutoff_day")?.toInt(), paymentDay = row.number("payment_day")?.toInt(), disabled = row.flag("disabled"),
                                // Entries of changes still waiting on this device may be numbered above the server's.
                                lastSequence = maxOf(row.number("last_sequence") ?: 0, ledger.maxSequence(id) ?: 0),
                                version = change.version, syncState = SyncState.SYNCED,
                                // ADR-0027: a joint account of someone else, used like the user's own.
                                ownerId = row.text("user_id").takeIf { row.text("access") == "joint" },
                                createdAt = row.text("created_at")?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() },
                                installmentMethod = row.text("installment_method"), firstInterestFree = row.flag("first_interest_free"), interestInOne = row.flag("interest_in_one"),
                                advanceInstallments = row.number("advance_installments")?.toInt(), abroadInstallments = row.number("abroad_installments")?.toInt(),
                                purchaseInstallments = row.number("purchase_installments")?.toInt(),
                                statementOn = row.text("statement_on"), statementMoreMinor = row.number("statement_more_minor"),
                                statementLateMinor = row.number("statement_late_minor"), statementOnly = row.text("statement_only"), cycleSince = row.text("cycle_since"),
                            ),
                        )
                    }
                    "card" -> {
                        val id = row.text("id")!!
                        if (id in busy) continue
                        db.cards().upsert(CardEntity(id, row.text("kind")!!, row.text("name"), row.text("account_id"), change.version))
                    }
                    "pocket" -> {
                        val id = row.text("id")!!
                        if (id in waitingPockets) continue
                        // What this device put in it from an income is now what the server says.
                        db.pockets().deleteUnsyncedIncomeMoves(id)
                        db.pockets().upsert(PocketEntity(id, row.text("account_id")!!, row.text("name")!!, row.text("color")!!, row.text("icon")!!, row.number("amount_minor")!!, change.version, row.text("income_percent")))
                    }
                    "pocket_move" -> {
                        val pocketId = row.text("pocket_id")!!
                        // One the user is deleting here takes its history with it.
                        if (pocketId in busy && db.pockets().pocket(pocketId) == null) continue
                        db.pockets().addMove(PocketMoveEntity(row.text("id")!!, pocketId, row.number("delta_minor")!!, row.number("amount_after_minor")!!, row.instant("recorded_at"), change.version, row.text("transaction_id"), row.text("income_percent")))
                    }
                    "transaction" -> {
                        val id = row.text("id")!!
                        if (id in busy) continue
                        ledger.upsertTransaction(
                            TransactionEntity(
                                id = id, type = row.text("type")!!, amountMinor = row.number("amount_minor")!!, currency = row.text("currency")!!.trim(),
                                accountId = row.text("account_id"), sourceAccountId = row.text("source_account_id"),
                                destinationAccountId = row.text("destination_account_id"), destinationAmountMinor = row.number("destination_amount_minor"),
                                effectiveRate = row.text("effective_rate"), categoryId = row.text("category_id"), note = row.text("note"),
                                counterpartyId = row.text("counterparty_id"), paymentMethod = row.text("payment_method"),
                                warrantyMonths = row.number("warranty_months")?.toInt(), warrantyProduct = row.text("warranty_product"),
                                grossAmountMinor = row.number("gross_amount_minor"), installments = row.number("installments")?.toInt() ?: 1,
                                origin = row.text("origin") ?: "manual", originRef = row.text("origin_ref"), recordedAt = row.instant("recorded_at"), recordedZone = row.text("recorded_zone")!!,
                                localRate = row.text("local_rate"), deleted = row.flag("deleted"), version = change.version, syncState = SyncState.SYNCED,
                                // BR-ACC-021, BR-ACC-024: who recorded it in a joint account, and whether its author still exists.
                                recordedBy = row.text("user_id").takeIf { row.text("access") == "joint" },
                                authorKnown = !("author_id" in row && row.text("author_id") == null), groupId = row.text("group_id"),
                                authorName = row.text("author_name"), rejectedRepayment = row.flag("rejected_repayment"),
                                originalAmountMinor = row.number("original_amount_minor"), originalCurrency = row.text("original_currency")?.trim(),
                                prepaidPlan = row.text("prepaid_plan"), occurredOn = row.text("occurred_on"),
                                refundedMinor = row.number("refunded_minor") ?: 0, interestFree = row.flag("interest_free"), interestInOne = row.flag("interest_in_one"), debitCardId = row.text("debit_card_id"),
                                warrantySetAt = row.moment("warranty_set_at"),
                            ),
                        )
                        ledger.deleteTags(id)
                        val tags = (row["tag_ids"] as? JsonArray).orEmpty().map { TransactionTagEntity(id, it.jsonPrimitive.content) }
                        if (tags.isNotEmpty()) ledger.insertTags(tags)
                        // DEC-190: the operating costs travel with their transaction.
                        ledger.deleteOperatingCosts(id)
                        val costs = (row["operating_costs"] as? JsonArray).orEmpty().mapIndexedNotNull { i, item ->
                            val o = item as? kotlinx.serialization.json.JsonObject ?: return@mapIndexedNotNull null
                            val concept = (o["concept"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapIndexedNotNull null
                            val amount = (o["amount_minor"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: return@mapIndexedNotNull null
                            com.yourfinanceapp.app.core.db.TransactionOperatingCostEntity(id, i + 1, concept, amount)
                        }
                        if (costs.isNotEmpty()) ledger.insertOperatingCosts(costs)
                    }
                    "account_entry" -> {
                        val transactionId = row.text("transaction_id")!!
                        if (transactionId in busy) continue
                        val accountId = row.text("account_id")!!
                        val sequence = row.number("sequence")!!
                        // The server's numbering wins: an entry this device numbered the same moves after the others.
                        ledger.deleteEntryRows(accountId, transactionId)
                        ledger.entryAt(accountId, sequence)?.let { local ->
                            ledger.moveEntry(accountId, sequence, maxOf(ledger.maxSequence(accountId) ?: 0, sequence) + 1)
                            ledger.account(local.accountId)?.let { account ->
                                ledger.setBalance(account.id, account.balanceMinor, maxOf(account.lastSequence, ledger.maxSequence(accountId) ?: 0))
                            }
                        }
                        ledger.insertEntry(
                            AccountEntryEntity(
                                accountId, sequence, transactionId, row.number("delta_minor")!!, row.number("balance_after_minor")!!,
                                row.instant("recorded_at"), row.flag("deleted"), generation,
                            ),
                        )
                    }
                    "planned_payment" -> {
                        val id = row.text("id")!!
                        // What the user changed here and has not been uploaded stays, its reminders included.
                        if (id in busy) continue
                        plans.upsertPayment(
                            PlannedPaymentEntity(
                                id = id, type = row.text("type")!!, name = row.text("name")!!, categoryId = row.text("category_id"),
                                accountId = row.text("account_id")!!, amountMinor = row.number("amount_minor")!!, currency = row.text("currency")!!.trim(),
                                paymentMethod = row.text("payment_method")!!, frequency = row.text("frequency") ?: "one_time",
                                paymentDate = row.text("payment_date")!!, installmentPlanId = row.text("installment_plan_id"),
                                nameAuto = row.flag("name_auto"), description = row.text("description"), counterpartyId = row.text("counterparty_id"),
                                reminder = row.text("reminder") ?: "none",
                                reminders = (row["reminders"] as? kotlinx.serialization.json.JsonArray)?.joinToString(",") { it.jsonPrimitive.content },
                                remindAt = row.text("remind_at")?.take(5), remindSetAt = row.moment("remind_set_at"),
                                recUnit = row.text("rec_unit"), recEvery = row.number("rec_every")?.toInt(),
                                recWeekdays = row.number("rec_weekdays")?.toInt(), recMonthlyMode = row.text("rec_monthly_mode"),
                                recMonthDay = row.number("rec_month_day")?.toInt(), recOrdinal = row.number("rec_ordinal")?.toInt(),
                                recWeekday = row.number("rec_weekday")?.toInt(), recEnd = row.text("rec_end"), recUntil = row.text("rec_until"),
                                recCount = row.number("rec_count")?.toInt(), version = change.version,
                                split = row.text("split"), perPerson = row["per_person"]?.takeIf { it !is JsonNull }?.toString(),
                                ownerId = row.text("user_id").takeIf { row.text("access") == "joint" },
                                planRate = row.text("plan_rate"), planMethod = row.text("plan_method"), planFirstInterestFree = row.flag("plan_first_interest_free"), cardId = row.text("card_id"),
                                destinationAccountId = row.text("destination_account_id"), debitCardId = row.text("debit_card_id"),
                                planStartOn = row.text("plan_start_on"), planPrincipalMinor = row.number("plan_principal_minor"),
                            ),
                        )
                        plans.deleteTags(id)
                        val tags = (row["tag_ids"] as? JsonArray).orEmpty().map { PlannedPaymentTagEntity(id, it.jsonPrimitive.content) }
                        if (tags.isNotEmpty()) plans.insertTags(tags)
                    }
                    "occurrence" -> {
                        val id = row.text("id")!!
                        if (id in busy) continue
                        plans.upsertOccurrence(
                            OccurrenceEntity(
                                id = id, plannedPaymentId = row.text("planned_payment_id")!!, dueDate = row.text("due_date")!!,
                                state = row.text("state") ?: "pending", transactionId = row.text("transaction_id"),
                                principalMinor = row.number("principal_minor"), interestMinor = row.number("interest_minor"),
                                effectiveRate = row.text("effective_rate"), version = change.version, insuranceMinor = row.number("insurance_minor") ?: 0,
                            ),
                        )
                    }
                    "notification" -> {
                        val id = row.text("id")!!
                        // DEC-212: a cleared entry leaves the inbox; so does one older than a clearing still to upload.
                        val clearedHere = db.outbox().ofType(com.yourfinanceapp.app.notifications.domain.NotificationUseCases.CLEAR).maxOfOrNull { c ->
                            runCatching { java.time.Instant.parse(Json.parseToJsonElement(c.payload).jsonObject["until"]!!.jsonPrimitive.content).toEpochMilli() }.getOrDefault(0L)
                        }
                        // Read never turns unread again: a mark-read still waiting in the outbox is kept (BR-NOT-004).
                        val readHere = db.notifications().notification(id)?.read == true
                        // Nor does one that this phone raised come back once it was cleared here (BR-NOT-010).
                        val gone = row.flag("cleared") || (clearedHere != null && row.instant("created_at") <= clearedHere) || db.notices().raised(id)?.cleared == true
                        if (gone) db.notifications().delete(id)
                        else db.notifications().upsert(
                            NotificationEntity(
                                id = id, type = row.text("type")!!, title = row.text("title")!!, body = row.text("body")!!,
                                targetType = row.text("target_type"), targetId = row.text("target_id"), read = row.flag("read") || readHere,
                                createdAt = row.instant("created_at"), version = change.version,
                            ),
                        )
                    }
                    "app_user" -> {
                        // FR-AUT-008 to FR-AUT-014: names, username, email, icon and photo version.
                        val username = row.text("username")
                        if (ProfileEditor.ENTITY !in busy && username != null) {
                            db.profile().upsert(
                                ProfileEntity(
                                    userId = row.text("id")!!, username = username, firstName = row.text("first_name")!!,
                                    lastName = row.text("last_name")!!, email = row.text("email")!!, country = row.text("country")!!.trim(),
                                    profileIcon = row.text("profile_icon")!!, photoVersion = row.number("profile_photo_version")?.toInt(), version = change.version,
                                ),
                            )
                        }
                        // BR-HOM-006: the home layout of the profile; a change waiting here is kept.
                        if (HomeUseCases.ENTITY !in busy && row.containsKey("home_cards")) {
                            fun list(key: String) = (row[key] as? kotlinx.serialization.json.JsonArray).orEmpty().map { it.jsonPrimitive.content }
                            val periods = (row["card_periods"] as? JsonObject).orEmpty().entries.joinToString(",") { "${it.key}=${it.value.jsonPrimitive.content}" }
                            db.home().upsert(HomeLayoutEntity(cards = list("home_cards").joinToString(","), accounts = list("home_accounts").joinToString(","), periods = periods))
                        }
                        if (SettingsUseCases.ENTITY !in busy) {
                        // BR-AUT-010: the preferences stored in the profile; a change waiting here is kept.
                        db.preferences().upsert(
                            PreferencesEntity(
                                language = row.text("language")!!, theme = row.text("theme")!!, appearanceMode = row.text("appearance_mode")!!,
                                hideAmounts = row.flag("hide_amounts"), numberFormat = row.text("number_format")!!,
                                monthStartDay = row.number("month_start_day")!!.toInt(), emailOptOut = row.flag("email_opt_out"), version = change.version,
                                // Servers before DEC-160 send neither: their defaults.
                                whiteText = row.flag("white_text"), soundsEnabled = row.text("sounds_enabled")?.toBoolean() ?: true,
                                // Servers before DEC-161 do not send it: the default pair.
                                darkIconColors = DarkIconColors.fromCode(row.text("dark_icon_colors")).code,
                                smallExpenseMinor = row.number("small_expense_minor"), smallExpenseCurrency = row.text("small_expense_currency"),
                            ),
                        )
                        }
                    }
                    // SOC: the other user comes with public fields only (BR-SOC-002); without them the row is skipped.
                    "friendship" -> row.other()?.let { other ->
                        db.social().upsertFriend(
                            FriendEntity(
                                friendshipId = row.text("id")!!, userId = other.text("id")!!, username = other.text("username")!!,
                                firstName = other.text("first_name")!!, lastName = other.text("last_name")!!, profileIcon = other.text("profile_icon")!!,
                                photoVersion = other.number("profile_photo_version")?.toInt(), since = row.instant("created_at"), version = change.version,
                            ),
                        )
                    }
                    "friend_request" -> row.other()?.let { other ->
                        db.social().upsertRequest(
                            FriendRequestEntity(
                                id = row.text("id")!!, incoming = row.text("sender_id") == other.text("id"), userId = other.text("id")!!,
                                username = other.text("username")!!, firstName = other.text("first_name")!!, lastName = other.text("last_name")!!,
                                profileIcon = other.text("profile_icon")!!, photoVersion = other.number("profile_photo_version")?.toInt(),
                                state = row.text("state")!!, createdAt = row.instant("created_at"), version = change.version,
                            ),
                        )
                    }
                    "user_block" -> row.other()?.let { other ->
                        db.social().upsertBlocked(
                            BlockedUserEntity(
                                blockId = row.text("id")!!, userId = other.text("id")!!, username = other.text("username")!!,
                                firstName = other.text("first_name")!!, lastName = other.text("last_name")!!, profileIcon = other.text("profile_icon")!!,
                                photoVersion = other.number("profile_photo_version")?.toInt(), version = change.version,
                            ),
                        )
                    }
                    // ADR-0030: members and invitations, with public fields only; without them the row is skipped.
                    "membership" -> row.obj("member")?.let { member ->
                        db.sharing().upsertMember(
                            MembershipEntity(
                                id = row.text("id")!!, kind = row.text("kind")!!, thingId = row.text("thing_id")!!, userId = row.text("user_id")!!,
                                role = row.text("role")!!, joinedAt = row.instant("joined_at"), username = member.text("username")!!,
                                firstName = member.text("first_name")!!, lastName = member.text("last_name")!!, profileIcon = member.text("profile_icon")!!,
                                photoVersion = member.number("profile_photo_version")?.toInt(), version = change.version,
                            ),
                        )
                    }
                    "invitation" -> row.other()?.let { other ->
                        db.sharing().upsertInvitation(
                            InvitationEntity(
                                id = row.text("id")!!, kind = row.text("kind")!!, thingId = row.text("thing_id")!!, thingName = row.text("thing_name"),
                                incoming = row.text("inviter_id") == other.text("id"), inviterId = row.text("inviter_id")!!, inviteeId = row.text("invitee_id")!!,
                                otherUserId = other.text("id")!!, otherUsername = other.text("username")!!, otherFirstName = other.text("first_name")!!,
                                otherLastName = other.text("last_name")!!, otherProfileIcon = other.text("profile_icon")!!,
                                otherPhotoVersion = other.number("profile_photo_version")?.toInt(), state = row.text("state")!!,
                                createdAt = row.instant("created_at"), version = change.version,
                            ),
                        )
                    }
                    // Tables of features the device does not hold yet are skipped.
                }
            } catch (e: NullPointerException) {
                unreadable(change, e)
            } catch (e: IllegalArgumentException) {
                // Includes NumberFormatException and the JSON library's errors.
                unreadable(change, e)
            } catch (e: DateTimeParseException) {
                unreadable(change, e)
            }
        }
    }

    private suspend fun remove(gone: RemoteTombstone, busy: Set<String>) {
        if (gone.id in busy) return
        shared.remove(gone)
        val ledger = db.ledger()
        when (gone.table) {
            "account" -> {
                db.creditLimits().deleteOf(gone.id)
                ledger.deleteEntriesOfAccount(gone.id)
                ledger.deleteAccount(gone.id)
                db.pockets().removeOf(gone.id)
                // A joint account the user left: what the others recorded in it goes too (BR-ACC-025).
                ledger.deleteOthersTransactionsOf(gone.id)
                db.reload().deleteTransactionTags()
                db.reload().deleteOperatingCosts()
                leftThing("account", gone.id)
            }
            "card" -> db.cards().delete(gone.id)
            "pocket" -> db.pockets().remove(gone.id)
            "category" -> ledger.deleteCategory(gone.id)
            // Only after the user deleted all data (FR-SET-009).
            "transaction" -> {
                ledger.deleteTags(gone.id)
                ledger.deleteOperatingCosts(gone.id)
                ledger.deleteEntriesOfTransaction(gone.id)
                ledger.deleteTransactionRow(gone.id)
            }
            "tag" -> {
                ledger.detachTag(gone.id)
                ledger.deleteTag(gone.id)
            }
            "counterparty" -> db.counterparties().delete(gone.id)
            "debt" -> {
                db.debts().deleteRecordsOf(gone.id)
                db.debts().deleteDueDateChangesOf(gone.id)
                db.debts().delete(gone.id)
            }
            "debt_record" -> db.debts().deleteRecord(gone.id)
            "debt_due_date_change" -> db.debts().deleteDueDateChange(gone.id)
            "planned_payment" -> {
                db.sharedPlans().deletePaidOfPlan(gone.id)
                db.sharedPlans().deleteSettings(gone.id)
                db.plans().deleteTags(gone.id)
                db.plans().deleteOccurrencesOf(gone.id)
                db.plans().deletePayment(gone.id)
            }
            "occurrence" -> {
                db.sharedPlans().deletePaid(gone.id)
                db.plans().deleteOccurrence(gone.id)
            }
            "notification" -> db.notifications().delete(gone.id)
            "friendship" -> db.social().deleteFriend(gone.id)
            "friend_request" -> db.social().deleteRequest(gone.id)
            "user_block" -> db.social().deleteBlocked(gone.id)
            "membership" -> db.sharing().deleteMember(gone.id)
            "invitation" -> db.sharing().deleteInvitation(gone.id)
            // The user left a shared thing, or it was deleted: its members and sent invitations go too (ADR-0030).
            "shopping_list" -> leftThing("list", gone.id)
            "grp" -> leftThing("group", gone.id)
            "challenge" -> leftThing("challenge", gone.id)
        }
    }

    private suspend fun leftThing(kind: String, thingId: String) {
        db.sharing().deleteMembersOf(kind, thingId)
        db.sharing().deleteSentInvitationsOf(kind, thingId)
    }

    private fun unreadable(change: RemoteChange, e: Exception) {
        Log.w("YourFinanceApp", "skipped an unreadable row table=${change.table} version=${change.version} error=${e.javaClass.name}")
    }

    private fun JsonObject.text(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.number(key: String): Long? = text(key)?.toLong()
    private fun JsonObject.flag(key: String): Boolean = text(key) == "true"
    private fun JsonObject.other(): JsonObject? = obj("other")
    private fun JsonObject.obj(key: String): JsonObject? = this[key]?.takeIf { it !is JsonNull }?.jsonObject
    private fun JsonObject.instant(key: String): Long = moment(key)!!
    private fun JsonObject.moment(key: String): Long? = text(key)?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
}
