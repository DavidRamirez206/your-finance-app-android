package com.yourfinanceapp.app.pockets.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PocketEntity
import com.yourfinanceapp.app.core.db.PocketMoveEntity
import com.yourfinanceapp.app.core.db.remove
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Accounts
import com.yourfinanceapp.rules.account.Pockets
import com.yourfinanceapp.rules.ledger.AccountType
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A pocket as the user fills it: a new one in [accountId], or the one with [id]; [incomePercent] is the part of each new income it takes (BR-ACC-035). */
data class PocketInput(val accountId: String, val name: String, val color: String, val icon: String, val id: String? = null, val incomePercent: BigDecimal? = null)

/** An account and its pockets; [accepts] is whether it can have them at all (BR-ACC-032). */
data class AccountPockets(val account: AccountEntity, val pockets: List<PocketEntity>, val accepts: Boolean) {
    val pocketedMinor: Long get() = pockets.sumOf { it.amountMinor }
    val availableMinor: Long get() = Pockets.availableMinor(account.balanceMinor, pocketedMinor)
}

/** Pockets on the device (FR-ACC-027, FR-ACC-028), offline: each change is written here and queued for the server. */
class PocketUseCases(private val db: AppDatabase, private val outbox: Outbox, private val clock: ServerClock) {
    /** Null when the account is gone. */
    fun observe(accountId: String): Flow<AccountPockets?> = combine(db.ledger().observeAccounts(), db.pockets().observe(accountId), db.sharing().observeMembers("account", accountId)) { accounts, pockets, _ ->
        accounts.firstOrNull { it.id == accountId }?.let { AccountPockets(it, pockets, AccountType.fromCode(it.type).acceptsPockets && !joint(it)) }
    }

    /** The newest first. */
    fun moves(pocketId: String): Flow<List<PocketMoveEntity>> = db.pockets().observeMoves(pocketId)

    private suspend fun joint(account: AccountEntity) = account.ownerId != null || db.sharing().isJoint(account.id)

    suspend fun create(input: PocketInput, id: String = UUID.randomUUID().toString()): RuleResult<String> = write("pockets.create") {
        val account = db.ledger().account(input.accountId) ?: gone()
        if (account.disabled) throw RuleStop("BR-ACC-026", "disabled")
        Pockets.checkNew(AccountType.fromCode(account.type), joint(account), db.pockets().of(account.id).size).orStop()
        val pocket = checked(PocketEntity(id, account.id, input.name, input.color, input.icon), input.incomePercent)
        db.pockets().upsert(pocket)
        send("CreatePocket", id) { put("accountId", account.id); data(pocket) }
        id
    }

    suspend fun update(input: PocketInput): RuleResult<String> = write("pockets.update") {
        val current = db.pockets().pocket(input.id!!) ?: gone()
        val pocket = checked(current.copy(name = input.name, color = input.color, icon = input.icon), input.incomePercent)
        db.pockets().upsert(pocket)
        send("UpdatePocket", pocket.id) { data(pocket) }
        pocket.id
    }

    /** Only an empty one: its money goes back to the account first (DEC-279); one a goal saves in stays (BR-GOL-009). */
    suspend fun delete(id: String): RuleResult<String> = write("pockets.delete") {
        val pocket = db.pockets().pocket(id) ?: gone()
        if (db.pockets().goalOf(id) != null) throw RuleStop(Pockets.RULE, "goal")
        Pockets.checkDelete(pocket.amountMinor).orStop()
        db.pockets().remove(id)
        send("DeletePocket", id) { put("onlyEmpty", true) }
        id
    }

    /** Puts [amountMinor] of what the account has available in the pocket. */
    suspend fun put(id: String, amountMinor: Long): RuleResult<String> = write("pockets.put") {
        val pocket = db.pockets().pocket(id) ?: gone()
        val account = db.ledger().account(pocket.accountId) ?: gone()
        move(pocket, amountMinor, Pockets.put(amountMinor, pocket.amountMinor, Pockets.availableMinor(account.balanceMinor, db.pockets().pocketedMinor(account.id))).orStop())
    }

    /** Takes [amountMinor] out of the pocket: the account can spend it again. */
    suspend fun take(id: String, amountMinor: Long): RuleResult<String> = write("pockets.take") {
        val pocket = db.pockets().pocket(id) ?: gone()
        move(pocket, -amountMinor, Pockets.take(amountMinor, pocket.amountMinor).orStop())
    }

    private suspend fun move(pocket: PocketEntity, deltaMinor: Long, after: Long): String {
        val time = clock.now()
        val id = UUID.randomUUID().toString()
        db.pockets().upsert(pocket.copy(amountMinor = after))
        db.pockets().addMove(PocketMoveEntity(id, pocket.id, deltaMinor, after, time.instant.toEpochMilli()))
        // Queued under the pocket, so what is downloaded meanwhile does not undo what it holds here.
        outbox.enqueue("MovePocketMoney", pocket.id, buildJsonObject { put("id", id); put("pocketId", pocket.id); put("deltaMinor", deltaMinor) }, time)
        return pocket.id
    }

    /** The name, the color, the icon and the part of each income, ready to store. */
    private suspend fun checked(pocket: PocketEntity, incomePercent: BigDecimal?): PocketEntity {
        val others = db.pockets().of(pocket.accountId).filter { it.id != pocket.id }
        val name = Pockets.checkName(pocket.name, others.map { it.name }).orStop()
        val color = (Accounts.checkColor(pocket.color) as? RuleResult.Ok)?.value ?: throw RuleStop(Pockets.RULE, "color")
        if (pocket.icon.isBlank()) throw RuleStop(Pockets.RULE, "icon")
        val percent = Pockets.checkIncomePercent(incomePercent, others.mapNotNull { it.incomePercent?.let(::BigDecimal) }).orStop()
        return pocket.copy(name = name, color = color, incomePercent = percent?.toPlainString())
    }

    private fun JsonObjectBuilder.data(pocket: PocketEntity) { put("name", pocket.name); put("color", pocket.color); put("icon", pocket.icon); put("incomePercent", pocket.incomePercent ?: "0") }
    private suspend fun send(type: String, id: String, data: JsonObjectBuilder.() -> Unit) = outbox.enqueue(type, id, buildJsonObject { put("id", id); data() }, clock.now())
    private fun gone(): Nothing = throw RuleStop("BR-XCT-008", "it no longer exists")

    private suspend fun write(name: String, block: suspend () -> String): RuleResult<String> = safely(name) {
        try {
            RuleResult.ok(db.withTransaction { block() })
        } catch (e: RuleStop) {
            e.result
        }
    }
}
