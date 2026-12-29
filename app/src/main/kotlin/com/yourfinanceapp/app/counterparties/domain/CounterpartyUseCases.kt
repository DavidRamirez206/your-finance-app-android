package com.yourfinanceapp.app.counterparties.domain

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.db.SearchSql
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.counterparties.data.CounterpartyApi
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.counterparty.Counterparties
import com.yourfinanceapp.rules.counterparty.CounterpartyItem
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.counterparty.CounterpartyNames
import com.yourfinanceapp.rules.counterparty.CounterpartyReferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** Outcome of linking a counterparty to a user, which needs the server (BR-XCT-009). */
sealed interface LinkResult {
    data class Linked(val username: String) : LinkResult

    /** Refused for [ruleId]; [reason] is the last part of the message key (`not_friend`). */
    data class Refused(val ruleId: String, val reason: String?) : LinkResult

    /** No connection or no answer: nothing changed, the user can try again. */
    data object NoConnection : LinkResult

    /** The counterparty itself is not uploaded yet: linking can be tried once it is. */
    data object WaitingUpload : LinkResult
}

/**
 * Counterparties on the device (FR-CPT-001 to FR-CPT-005): names and deletion work offline through the
 * outbox; linking to a user goes to the server. Every change is validated first with [check], before the
 * user is asked to confirm (BR-XCT-010); nothing is written until the change is confirmed.
 */
class CounterpartyUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val api: CounterpartyApi,
) {
    /** BR-CPT-001: what would be saved; writes nothing, so declining the confirmation leaves no trace. */
    fun check(firstName: String?, lastName: String?, kind: CounterpartyKind = CounterpartyKind.PERSON): RuleResult<CounterpartyNames> = Counterparties.check(kind, firstName, lastName)

    /** FR-CPT-002, BR-CPT-002: one registry for payers, payees and debt parties, searched while typing. */
    fun observe(query: String = ""): Flow<List<CounterpartyEntity>> =
        db.counterparties().observeQuery(SearchSql.query("select * from counterparty", query, listOf(SearchSql.like("firstNameKey"), SearchSql.like("lastNameKey"))))
            .map { found ->
                val byId = found.associateBy { it.id }
                Counterparties.sorted(found.filter { it.saved }.map { CounterpartyItem(it.id, it.firstName, it.lastName, it.linkedUsername) }).mapNotNull { byId[it.id] }
            }

    /** DEC-172: the banks the user borrowed from, by name. */
    fun observeBanks(): Flow<List<CounterpartyEntity>> = db.counterparties().observeAll().map { all -> all.filter { it.kind == "bank" && it.saved }.sortedBy { it.firstNameKey } }

    /** DEC-172: a bank is saved like a person, with its name only; works offline. */
    suspend fun createBank(name: String?, id: String = UUID.randomUUID().toString(), saved: Boolean = true): RuleResult<String> = safely("counterparties.createBank") {
        val names = when (val checked = Counterparties.checkBankName(name)) {
            is RuleResult.Rejected -> return@safely checked
            is RuleResult.Ok -> checked.value
        }
        val time = clock.now()
        db.withTransaction {
            db.counterparties().upsert(CounterpartyEntity(id, names.firstName, "", kind = "bank", saved = saved))
            outbox.enqueue("CreateCounterparty", id, buildJsonObject { put("id", id); put("firstName", names.firstName); put("kind", "bank"); put("saved", saved) }, time)
        }
        RuleResult.ok(id)
    }

    /** FR-CPT-001: works offline; a username is linked afterwards with [link]. */
    /** DEC-182: [saved] false keeps it out of the lists; it is used only by what the user is recording. */
    suspend fun create(firstName: String?, lastName: String?, id: String = UUID.randomUUID().toString(), saved: Boolean = true, kind: CounterpartyKind = CounterpartyKind.PERSON): RuleResult<String> = safely("counterparties.create") {
        val names = when (val checked = check(firstName, lastName, kind)) {
            is RuleResult.Rejected -> return@safely checked
            is RuleResult.Ok -> checked.value
        }
        val time = clock.now()
        db.withTransaction {
            db.counterparties().upsert(CounterpartyEntity(id, names.firstName, names.lastName, kind = kind.code, saved = saved))
            outbox.enqueue("CreateCounterparty", id, payload(id, names, kind, saved), time)
        }
        RuleResult.ok(id)
    }

    /** FR-CPT-003: new names; records show them, since they refer to the counterparty. */
    suspend fun rename(id: String, firstName: String?, lastName: String?, kind: CounterpartyKind = CounterpartyKind.PERSON): RuleResult<String> = safely("counterparties.rename") {
        val names = when (val checked = check(firstName, lastName, kind)) {
            is RuleResult.Rejected -> return@safely checked
            is RuleResult.Ok -> checked.value
        }
        val time = clock.now()
        db.withTransaction {
            val current = db.counterparties().counterparty(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "not_found")
            val allowed = Counterparties.checkKind(CounterpartyKind.ofOrNull(current.kind) ?: CounterpartyKind.PERSON, kind, linked = current.linkedUsername != null)
            if (allowed is RuleResult.Rejected) return@withTransaction allowed
            db.counterparties().upsert(current.copy(firstName = names.firstName, lastName = names.lastName, kind = kind.code))
            outbox.enqueue("UpdateCounterparty", id, payload(id, names, kind), time)
            RuleResult.ok(id)
        }
    }

    /** AC-CPT-003-02: removing the link needs no lookup, so it works offline. */
    suspend fun unlink(id: String): RuleResult<String> = safely("counterparties.unlink") {
        val time = clock.now()
        db.withTransaction {
            db.counterparties().counterparty(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "not_found")
            db.counterparties().setLinkedUsername(id, null)
            outbox.enqueue("UnlinkCounterparty", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /** FR-CPT-004, BR-CPT-004: refused while anything on this device refers to it; the server checks again. */
    suspend fun delete(id: String): RuleResult<String> = safely("counterparties.delete") {
        val time = clock.now()
        db.withTransaction {
            val dao = db.counterparties()
            dao.counterparty(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "not_found")
            val references = CounterpartyReferences(dao.transactionsUsing(id), dao.plannedPaymentsUsing(id), db.debts().debtsWith(id))
            when (val checked = Counterparties.checkDelete(references)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> Unit
            }
            dao.forgetCounterparty(id)
            dao.delete(id)
            outbox.enqueue("DeleteCounterparty", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /** What [delete] would answer, before asking to confirm; writes nothing. */
    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { delete(id) }

    /**
     * FR-CPT-005: one of the user's friends, chosen from the friends list (BR-CPT-003, DEC-108). Nothing is
     * sent while the counterparty itself waits to be uploaded, so the server always knows it.
     */
    suspend fun link(id: String, friendUserId: String): LinkResult = guardedSuspend("counterparties.link", LinkResult.NoConnection) {
        val isFriend = db.social().isFriend(friendUserId)
        (Counterparties.checkLinkTarget(isFriend) as? RuleResult.Rejected)?.let {
            return@guardedSuspend LinkResult.Refused(it.violation.ruleId, it.violation.detail)
        }
        return@guardedSuspend try {
            if (db.outbox().pendingFor(id) > 0) return@guardedSuspend LinkResult.WaitingUpload
            when (val answer = api.link(id, friendUserId)) {
                is LinkAnswer.Linked -> {
                    db.counterparties().setLinkedUsername(id, answer.username)
                    LinkResult.Linked(answer.username)
                }
                is LinkAnswer.Refused -> LinkResult.Refused(answer.ruleId, answer.messageKey.split('.').takeIf { it.size > 2 }?.last())
                LinkAnswer.NoConnection -> LinkResult.NoConnection
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            LinkResult.NoConnection
        }
    }

    private fun payload(id: String, names: CounterpartyNames, kind: CounterpartyKind, saved: Boolean = true) = buildJsonObject {
        put("id", id)
        put("firstName", names.firstName)
        put("lastName", names.lastName)
        put("kind", kind.code)
        if (!saved) put("saved", false)
    }
}
