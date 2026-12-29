package com.yourfinanceapp.app.tags.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.SearchSql
import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.tag.TagReferences
import com.yourfinanceapp.rules.tag.Tags
import com.yourfinanceapp.rules.text.TextKey
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Tags on the device (FR-TAG-001 to FR-TAG-004); every change is queued for the server. */
class TagUseCases(private val db: AppDatabase, private val outbox: Outbox, private val clock: ServerClock) {

    /** FR-TAG-002: by name, searched by fragments (BR-XCT-012). */
    fun observe(query: String = ""): Flow<List<TagEntity>> =
        db.ledger().observeTagQuery(SearchSql.query("select * from tag", query, listOf(SearchSql.like("nameKey"))))
            .map { Tags.sorted(it) { tag -> tag.name } }

    /** FR-TAG-001, BR-TAG-001. */
    suspend fun create(name: String, color: String?, id: String = UUID.randomUUID().toString()): RuleResult<String> = safely("tags.create") {
        val time = clock.now()
        db.withTransaction {
            val tag = when (val checked = Tags.check(name, color, db.ledger().tagKeys(id).toSet())) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.ledger().upsertTag(TagEntity(id, tag.name, TextKey.of(tag.name), tag.color))
            outbox.enqueue("CreateTag", id, buildJsonObject { put("id", id); put("name", tag.name); put("color", tag.color) }, time)
            RuleResult.ok(id)
        }
    }

    /** FR-TAG-003, BR-TAG-001: every record shows the new name and color. */
    suspend fun update(id: String, name: String, color: String?): RuleResult<String> = safely("tags.update") {
        val time = clock.now()
        db.withTransaction {
            val current = db.ledger().tag(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the tag no longer exists")
            val tag = when (val checked = Tags.check(name, color, db.ledger().tagKeys(id).toSet())) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.ledger().upsertTag(current.copy(name = tag.name, nameKey = TextKey.of(tag.name), color = tag.color))
            outbox.enqueue("UpdateTag", id, buildJsonObject { put("id", id); put("name", tag.name); put("color", tag.color) }, time)
            RuleResult.ok(id)
        }
    }

    /**
     * FR-TAG-004, BR-TAG-002 (DEC-096): refused while a transaction on this device that is not deleted or
     * a planned payment carries it; deleted transactions lose it. Budgets are checked by the server,
     * which names them.
     */
    suspend fun delete(id: String): RuleResult<String> = safely("tags.delete") {
        val time = clock.now()
        db.withTransaction {
            db.ledger().tag(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the tag no longer exists")
            val references = TagReferences(db.ledger().transactionsWithTag(id), db.ledger().plannedPaymentsWithTag(id), db.ledger().budgetsOf("tag", id))
            when (val checked = Tags.checkDelete(references)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> Unit
            }
            db.ledger().detachTag(id)
            db.ledger().deleteTag(id)
            outbox.enqueue("DeleteTag", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    // ---- checks before asking to confirm (BR-XCT-010) ----

    suspend fun checkCreate(name: String, color: String?): RuleResult<String> = db.dryRun { create(name, color) }

    suspend fun checkUpdate(id: String, name: String, color: String?): RuleResult<String> = db.dryRun { update(id, name, color) }

    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { delete(id) }
}
