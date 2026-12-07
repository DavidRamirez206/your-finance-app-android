package com.yourfinanceapp.app.categories.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.category.Categories
import com.yourfinanceapp.rules.text.TextKey
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * FR-CAT-004: name, nature and icon of a category the user created; only the icon of a default one, whose
 * name always comes from the app in the current language (BR-CAT-007).
 */
class CategoryUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val names: DefaultCategoryNames,
) {
    private val schedules = InstallmentSchedules(db, names)

    /** [name] is null for a default category: sending one is a rename, which is refused. */
    suspend fun update(id: String, name: String?, nature: String, icon: String): RuleResult<String> {
        val time = clock.now()
        return db.withTransaction {
            val current = db.ledger().category(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists")
            val siblings = db.ledger().siblings(id, current.type, current.parentId).mapNotNull { names.nameOf(it) }.map { TextKey.of(it) }.toSet()
            val change = when (val checked = Categories.checkEdit(current.defaultKey != null, current.nature, name, nature, icon, siblings)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.ledger().upsertCategory(current.copy(name = change.name, nature = change.nature, icon = change.icon))
            // BR-PLN-014: automatic names made of this category follow it.
            schedules.refreshNames()
            outbox.enqueue(
                "UpdateCategory", id,
                buildJsonObject {
                    put("id", id)
                    put("name", change.name)
                    put("nature", change.nature)
                    put("icon", change.icon)
                },
                time,
            )
            RuleResult.ok(id)
        }
    }
}
