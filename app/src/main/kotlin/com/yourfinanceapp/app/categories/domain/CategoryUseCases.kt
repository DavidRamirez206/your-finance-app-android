package com.yourfinanceapp.app.categories.domain

import com.yourfinanceapp.app.core.safely
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.category.Categories
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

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

    /** BR-CAT-003: own names of the siblings, and default ones in every language of the app. */
    private suspend fun siblingKeys(type: String, parentId: String?, exceptId: String?): Set<String> {
        val siblings = db.ledger().siblings(exceptId.orEmpty(), type, parentId)
        return Categories.siblingKeys(siblings.mapNotNull { it.name }, siblings.mapNotNull { it.defaultKey }.flatMap(names::inEveryLanguage))
    }

    /**
     * FR-CAT-002, FR-CAT-003: a category of [type], or a subcategory of [parentId], which takes the type
     * and the visibility of its category.
     */
    suspend fun create(name: String, icon: String, nature: String = "none", type: String? = null, parentId: String? = null): RuleResult<String> = safely("categories.create") {
        val time = clock.now()
        val id = UUID.randomUUID().toString()
        return db.withTransaction {
            val parent = parentId?.let { db.ledger().category(it) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists") }
            val actualType = parent?.type ?: type?.takeIf { it == "income" || it == "expense" } ?: return@withTransaction RuleResult.rejected("BR-CAT-008", "income or expense")
            val created = when (
                val checked = Categories.checkCreate(
                    name, nature, icon, siblingKeys(actualType, parentId, null),
                    parentIsTopLevel = parent == null || parent.parentId == null,
                    parentHasSameType = type == null || parent == null || type == parent.type,
                )
            ) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.ledger().upsertCategory(CategoryEntity(id, parentId, actualType, created.name, null, created.nature, created.icon, parent?.visible ?: true))
            outbox.enqueue(
                "CreateCategory", id,
                buildJsonObject {
                    put("id", id)
                    put("parentId", parentId)
                    put("type", actualType.takeIf { parentId == null })
                    put("name", created.name)
                    put("nature", created.nature)
                    put("icon", created.icon)
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    /** [name] is null for a default category: sending one is a rename, which is refused. */
    suspend fun update(id: String, name: String?, nature: String, icon: String): RuleResult<String> = safely("categories.update") {
        val time = clock.now()
        return db.withTransaction {
            val current = db.ledger().category(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists")
            val siblings = siblingKeys(current.type, current.parentId, id)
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
