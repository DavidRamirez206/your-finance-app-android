package com.yourfinanceapp.app.shopping.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.ShoppingItemEntity
import com.yourfinanceapp.app.core.db.ShoppingListEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.OFFLINE_REASON
import com.yourfinanceapp.app.core.sync.ONLINE_CHANGE_RULE
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.asResult
import com.yourfinanceapp.app.core.sync.inOnlineWrite
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.sharing.AddedItem
import com.yourfinanceapp.rules.sharing.Contributions
import com.yourfinanceapp.rules.sharing.ListContribution
import com.yourfinanceapp.rules.shopping.ListRole
import com.yourfinanceapp.rules.shopping.ListTotals
import com.yourfinanceapp.rules.shopping.PricedItem
import com.yourfinanceapp.rules.shopping.ShoppingLists
import com.yourfinanceapp.rules.text.TextKey
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject

/** An item as the user typed it; the price is in the list's currency, 0 when unknown (BR-SHP-005). */
data class ItemInput(val name: String, val priceMinor: Long = 0, val bought: Boolean = false, val quantity: Int = 1)

/**
 * Shopping lists on the device (FR-SHP-001 to FR-SHP-007). A list only the user is in works offline: each
 * change is written here and queued for the server. A shared list is changed only with a connection
 * (BR-XCT-009): the change is checked here, sent at once and stored when the download brings it; it is
 * never queued (DEC-140). Offline it is refused before anything is sent. Invitations, leaving and removing
 * members are the common sharing actions (FR-SHP-008, FR-SHP-009).
 */
class ShoppingUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val online: OnlineCommands,
    private val isOnline: () -> Boolean,
) {
    fun observeLists(): Flow<List<ShoppingListEntity>> = db.shopping().observeLists()

    fun observeList(id: String): Flow<ShoppingListEntity?> = db.shopping().observeList(id)

    fun observeItems(listId: String): Flow<List<ShoppingItemEntity>> = db.shopping().observeItems(listId)

    /** FR-SHP-005: the sum of every price and of what is still to buy. */
    fun observeTotals(listId: String): Flow<ListTotals> =
        db.shopping().observeItems(listId).map { items -> ShoppingLists.totals(items.map { PricedItem(it.priceMinor, it.bought, it.quantity, it.recorded) }) }

    /** FR-SHR-005, BR-SHR-007: the items each member added and the sum of their prices; the key null is "Deleted user". */
    suspend fun contributions(listId: String): Map<String?, ListContribution> =
        Contributions.shoppingList(db.shopping().items(listId).map { AddedItem(it.createdBy, ShoppingLists.cost(it.priceMinor, it.quantity)) })

    /** BR-SHP-002: who the user is on the list. */
    suspend fun role(listId: String): ListRole {
        val me = db.profile().myId()
        val list = db.shopping().list(listId) ?: return ListRole.NONE
        return if (list.ownerId == me) ListRole.OWNER else ListRole.MEMBER
    }

    /** FR-SHP-001: the user owns the new list; items may come with it. */
    suspend fun create(name: String, description: String?, currency: String?, items: List<ItemInput> = emptyList(), id: String = UUID.randomUUID().toString(), icon: String? = null): RuleResult<String> =
        safely("shopping.create") {
            val time = clock.now()
            db.withTransaction {
                val me = db.profile().myId().ifEmpty { return@withTransaction RuleResult.rejected("BR-XCT-008", "no profile") }
                val list = when (val checked = ShoppingLists.checkList(name, description, currency, currencies())) {
                    is RuleResult.Rejected -> return@withTransaction checked
                    is RuleResult.Ok -> checked.value
                }
                (ShoppingLists.checkRoomFor(0, items.size) as? RuleResult.Rejected)?.let { return@withTransaction it }
                val stored = items.mapIndexed { index, item ->
                    when (val checked = ShoppingLists.checkItem(item.name, item.priceMinor, item.quantity)) {
                        is RuleResult.Rejected -> return@withTransaction checked
                        is RuleResult.Ok -> ShoppingItemEntity(UUID.randomUUID().toString(), id, checked.value.name, checked.value.priceMinor, item.bought, me, time.instant.toEpochMilli() + index, quantity = checked.value.quantity)
                    }
                }
                db.shopping().upsertList(ShoppingListEntity(id, me, list.name, TextKey.of(list.name), list.description, list.currency, icon = icon))
                stored.forEach { db.shopping().upsertItem(it) }
                outbox.enqueue(
                    "CreateShoppingList", id,
                    buildJsonObject {
                        put("id", id); put("name", list.name); put("description", list.description); put("currency", list.currency); put("icon", icon)
                        putJsonArray("items") {
                            stored.forEach { addJsonObject { put("id", it.id); put("name", it.name); put("priceMinor", it.priceMinor); put("bought", it.bought); put("quantity", it.quantity) } }
                        }
                    },
                    time,
                )
                RuleResult.ok(id)
            }
        }

    /** FR-SHP-003, BR-SHP-002: only the owner; prices are not converted when the currency changes. */
    suspend fun update(id: String, name: String, description: String?, currency: String?, icon: String? = null): RuleResult<String> = onList(id) { updateLocal(id, name, description, currency, icon) }

    private suspend fun updateLocal(id: String, name: String, description: String?, currency: String?, icon: String? = null): RuleResult<String> = safely("shopping.update") {
        val time = clock.now()
        db.withTransaction {
            val current = when (val found = writable(id, owner = true)) {
                is RuleResult.Rejected -> return@withTransaction found
                is RuleResult.Ok -> found.value
            }
            val list = when (val checked = ShoppingLists.checkList(name, description, currency, currencies())) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.shopping().upsertList(current.copy(name = list.name, nameKey = TextKey.of(list.name), description = list.description, currency = list.currency, icon = icon))
            outbox.enqueue(
                "UpdateShoppingList", id,
                buildJsonObject { put("id", id); put("name", list.name); put("description", list.description); put("currency", list.currency); put("icon", icon) }, time,
            )
            RuleResult.ok(id)
        }
    }

    /** FR-SHP-006, BR-SHP-003: only the owner; the list goes for everyone. */
    suspend fun delete(id: String): RuleResult<String> = onList(id) { deleteLocal(id) }

    private suspend fun deleteLocal(id: String): RuleResult<String> = safely("shopping.delete") {
        val time = clock.now()
        db.withTransaction {
            (writable(id, owner = true) as? RuleResult.Rejected)?.let { return@withTransaction it }
            db.shopping().deleteItemsOf(id)
            db.shopping().deleteList(id)
            outbox.enqueue("DeleteShoppingList", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /** FR-SHP-002: the owner and the members add items. */
    suspend fun addItem(listId: String, item: ItemInput, id: String = UUID.randomUUID().toString()): RuleResult<String> = onList(listId) { addItemLocal(listId, item, id) }

    private suspend fun addItemLocal(listId: String, item: ItemInput, id: String): RuleResult<String> = safely("shopping.addItem") {
        val time = clock.now()
        db.withTransaction {
            (writable(listId, owner = false) as? RuleResult.Rejected)?.let { return@withTransaction it }
            (ShoppingLists.checkRoomFor(db.shopping().items(listId).count { it.id != id }) as? RuleResult.Rejected)?.let { return@withTransaction it }
            val fields = when (val checked = ShoppingLists.checkItem(item.name, item.priceMinor, item.quantity)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.shopping().upsertItem(ShoppingItemEntity(id, listId, fields.name, fields.priceMinor, item.bought, db.profile().myId(), time.instant.toEpochMilli(), quantity = fields.quantity))
            outbox.enqueue(
                "AddShoppingItem", id,
                buildJsonObject { put("listId", listId); put("id", id); put("name", fields.name); put("priceMinor", fields.priceMinor); put("bought", item.bought); put("quantity", fields.quantity) }, time,
            )
            RuleResult.ok(id)
        }
    }

    /** FR-SHP-002: name, price and quantity of an item; without a [quantity] it keeps the one it has. */
    suspend fun updateItem(itemId: String, name: String, priceMinor: Long, quantity: Int? = null): RuleResult<String> = onItem(itemId) { updateItemLocal(itemId, name, priceMinor, quantity) }

    private suspend fun updateItemLocal(itemId: String, name: String, priceMinor: Long, quantity: Int?): RuleResult<String> = safely("shopping.updateItem") {
        val time = clock.now()
        db.withTransaction {
            val current = db.shopping().item(itemId) ?: return@withTransaction GONE
            (writable(current.listId, owner = false) as? RuleResult.Rejected)?.let { return@withTransaction it }
            val fields = when (val checked = ShoppingLists.checkItem(name, priceMinor, quantity ?: current.quantity)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.shopping().upsertItem(current.copy(name = fields.name, priceMinor = fields.priceMinor, quantity = fields.quantity))
            outbox.enqueue(
                "UpdateShoppingItem", itemId,
                buildJsonObject { put("listId", current.listId); put("id", itemId); put("name", fields.name); put("priceMinor", fields.priceMinor); put("quantity", fields.quantity) }, time,
            )
            RuleResult.ok(itemId)
        }
    }

    /** FR-SHP-004: marks an item as bought, or as still to buy. */
    suspend fun check(itemId: String, bought: Boolean): RuleResult<String> = onItem(itemId) { checkLocal(itemId, bought) }

    private suspend fun checkLocal(itemId: String, bought: Boolean): RuleResult<String> = safely("shopping.check") {
        val time = clock.now()
        db.withTransaction {
            val current = db.shopping().item(itemId) ?: return@withTransaction GONE
            (writable(current.listId, owner = false) as? RuleResult.Rejected)?.let { return@withTransaction it }
            db.shopping().upsertItem(current.copy(bought = bought, recorded = ShoppingLists.recordedAfter(current.recorded, bought)))
            outbox.enqueue("CheckShoppingItem", itemId, buildJsonObject { put("listId", current.listId); put("id", itemId); put("bought", bought) }, time)
            RuleResult.ok(itemId)
        }
    }

    /**
     * BR-SHP-008: the bought items of [ids] were recorded as an expense, or no longer are when it is taken back, so
     * nobody of the list records them twice.
     */
    suspend fun markRecorded(listId: String, ids: List<String>, recorded: Boolean = true): RuleResult<String> = onList(listId) { markRecordedLocal(listId, ids, recorded) }

    private suspend fun markRecordedLocal(listId: String, ids: List<String>, recorded: Boolean): RuleResult<String> = safely("shopping.markRecorded") {
        val time = clock.now()
        db.withTransaction {
            (writable(listId, owner = false) as? RuleResult.Rejected)?.let { return@withTransaction it }
            val changed = db.shopping().items(listId).filter { it.id in ids && it.bought && it.recorded != recorded }
            if (changed.isEmpty()) return@withTransaction RuleResult.ok(listId)
            changed.forEach { db.shopping().upsertItem(it.copy(recorded = recorded)) }
            outbox.enqueue(
                "RecordShoppingItems", listId,
                buildJsonObject { put("listId", listId); putJsonArray("ids") { changed.forEach { add(it.id) } }; put("recorded", recorded) }, time,
            )
            RuleResult.ok(listId)
        }
    }

    /**
     * DEC-199: marks every item of the list bought, or none, so a list can be used again. Each item that changes
     * is one check, like checking it by hand; it stops at the first refusal and says how many changed.
     */
    suspend fun checkAll(listId: String, bought: Boolean): RuleResult<Int> {
        var changed = 0
        for (item in db.shopping().items(listId).filter { it.bought != bought }) {
            val result = check(item.id, bought)
            if (result is RuleResult.Rejected) return result
            changed++
        }
        return RuleResult.ok(changed)
    }

    /** FR-SHP-002: removes an item. */
    suspend fun removeItem(itemId: String): RuleResult<String> = onItem(itemId) { removeItemLocal(itemId) }

    private suspend fun removeItemLocal(itemId: String): RuleResult<String> = safely("shopping.removeItem") {
        val time = clock.now()
        db.withTransaction {
            val current = db.shopping().item(itemId) ?: return@withTransaction GONE
            (writable(current.listId, owner = false) as? RuleResult.Rejected)?.let { return@withTransaction it }
            db.shopping().deleteItem(itemId)
            outbox.enqueue("RemoveShoppingItem", itemId, buildJsonObject { put("listId", current.listId); put("id", itemId) }, time)
            RuleResult.ok(itemId)
        }
    }

    // ---- checks before asking to confirm (BR-XCT-010): every check, nothing written ----

    suspend fun checkCreate(name: String, description: String?, currency: String?, items: List<ItemInput> = emptyList(), icon: String? = null): RuleResult<String> =
        db.dryRun { create(name, description, currency, items, icon = icon) }

    suspend fun checkUpdate(id: String, name: String, description: String?, currency: String?, icon: String? = null): RuleResult<String> = db.dryRun { updateLocal(id, name, description, currency, icon) }

    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { deleteLocal(id) }

    suspend fun checkRemoveItem(itemId: String): RuleResult<String> = db.dryRun { removeItemLocal(itemId) }

    private suspend fun onItem(itemId: String, change: suspend () -> RuleResult<String>): RuleResult<String> =
        onList(db.shopping().item(itemId)?.listId.orEmpty(), change)

    /**
     * BR-XCT-009, DEC-140: a list someone else is in is changed on the server first: [change] runs with all
     * its checks, is rolled back and sent at once, never queued. A list only the user is in is changed here.
     */
    private suspend fun onList(listId: String, change: suspend () -> RuleResult<String>): RuleResult<String> {
        // Inside a check ([dryRun]) the change only runs: nothing is sent before the user confirms.
        if (inOnlineWrite() || db.sharing().members("list", listId).size < 2) return change()
        return online.sendChange(OnlineCommands.COMMANDS, change).asResult()
    }

    /**
     * The list, when the user may change it now: it exists, their role allows it (BR-SHP-002), and a list
     * shared with someone is changed only with a connection (BR-XCT-009).
     */
    private suspend fun writable(listId: String, owner: Boolean): RuleResult<ShoppingListEntity> {
        val list = db.shopping().list(listId) ?: return GONE
        val role = role(listId)
        val allowed = if (owner) ShoppingLists.checkEditList(role) else ShoppingLists.checkEditItems(role)
        if (allowed is RuleResult.Rejected) return allowed
        val shared = db.sharing().members("list", listId).size > 1
        if (shared && !isOnline()) return RuleResult.rejected(ONLINE_CHANGE_RULE, OFFLINE_REASON)
        return RuleResult.ok(list)
    }

    private suspend fun currencies(): Set<String> = db.currencies().owned().map { it.code }.toSet()

    private companion object {
        val GONE = RuleResult.rejected("BR-XCT-008", "it no longer exists")
    }
}
