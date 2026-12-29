package com.yourfinanceapp.app.categories.domain

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import java.time.ZoneId
import java.time.LocalDate
import java.time.Instant
import com.yourfinanceapp.rules.text.Search
import com.yourfinanceapp.rules.category.CategoryUse
import com.yourfinanceapp.rules.category.CategoryReferences
import com.yourfinanceapp.app.core.db.SearchSql
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.db.upsertCategory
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
 * FR-CAT-004: name, nature and icon of a category the user created, and what it serves for (BR-CAT-011); a default
 * one keeps everything, and its name always comes from the app in the current language (BR-CAT-007).
 */
class CategoryUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val names: DefaultCategoryNames,
) {
    private val schedules = InstallmentSchedules(db, names)

    /** BR-CAT-003: own names of the siblings, and default ones in every language of the app. */
    private suspend fun siblingKeys(type: String, both: Boolean, parentId: String?, exceptId: String?): Set<String> {
        val siblings = db.ledger().siblings(exceptId.orEmpty(), type, both, parentId)
        return Categories.siblingKeys(siblings.mapNotNull { it.name }, siblings.mapNotNull { it.defaultKey }.flatMap(names::inEveryLanguage))
    }

    /**
     * FR-CAT-002, FR-CAT-003: a category of [type], for income and expense when [both], or a subcategory of
     * [parentId], which takes what its category serves for and its visibility.
     */
    suspend fun create(name: String, icon: String, nature: String = "none", type: String? = null, parentId: String? = null, both: Boolean = false): RuleResult<String> = safely("categories.create") {
        val time = clock.now()
        val id = UUID.randomUUID().toString()
        return db.withTransaction {
            val parent = parentId?.let { db.ledger().category(it) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists") }
            val actualType = parent?.type ?: type?.takeIf { it == "income" || it == "expense" } ?: return@withTransaction RuleResult.rejected("BR-CAT-008", "income or expense")
            val forBoth = parent?.bothTypes ?: both
            val created = when (
                val checked = Categories.checkCreate(
                    name, nature, icon, siblingKeys(actualType, forBoth, parentId, null),
                    parentIsTopLevel = parent == null || parent.parentId == null,
                    parentHasSameType = type == null || parent == null || type == parent.type,
                )
            ) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            db.ledger().upsertCategory(CategoryEntity(id, parentId, actualType, created.name, null, created.nature, created.icon, parent?.visible ?: true, bothTypes = forBoth))
            outbox.enqueue(
                "CreateCategory", id,
                buildJsonObject {
                    put("id", id)
                    put("parentId", parentId)
                    put("type", actualType.takeIf { parentId == null })
                    put("bothTypes", forBoth)
                    put("name", created.name)
                    put("nature", created.nature)
                    put("icon", created.icon)
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    /**
     * [name] is null for a default category: sending one is a rename, which is refused. [type] and [both] are what it
     * serves for (BR-CAT-011); without a type it stays as it was. Its subcategories serve for the same.
     */
    suspend fun update(id: String, name: String?, nature: String, icon: String, type: String? = null, both: Boolean = false): RuleResult<String> = safely("categories.update") {
        val time = clock.now()
        return db.withTransaction {
            val current = db.ledger().category(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists")
            val newType = type ?: current.type
            val newBoth = if (type == null) current.bothTypes else both
            val moves = newType != current.type || newBoth != current.bothTypes
            if (moves && current.parentId != null) return@withTransaction RuleResult.rejected("BR-CAT-008", "a subcategory has the type of its category")
            val siblings = siblingKeys(newType, newBoth, current.parentId, id)
            val change = when (val checked = Categories.checkEdit(current.defaultKey != null, current.nature, name, nature, icon, siblings)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> checked.value
            }
            if (moves) {
                Categories.checkServes(newType, newBoth, db.ledger().typesUsingCategory(id).toSet()).let { if (it is RuleResult.Rejected) return@withTransaction it }
                db.ledger().setSubcategoriesType(id, newType, newBoth)
            }
            db.ledger().upsertCategory(current.copy(name = change.name, nature = change.nature, icon = change.icon, type = newType, bothTypes = newBoth))
            // BR-PLN-014: automatic names made of this category follow it.
            schedules.refreshNames()
            outbox.enqueue(
                "UpdateCategory", id,
                buildJsonObject {
                    put("id", id)
                    put("name", change.name)
                    put("nature", change.nature)
                    put("icon", change.icon)
                    if (moves) { put("type", newType); put("bothTypes", newBoth) }
                },
                time,
            )
            RuleResult.ok(id)
        }
    }

    // ---- checks before asking to confirm (BR-XCT-010) ----

    suspend fun checkCreate(name: String, icon: String, nature: String = "none", type: String? = null, parentId: String? = null, both: Boolean = false): RuleResult<String> =
        db.dryRun { create(name, icon, nature, type, parentId, both) }

    suspend fun checkUpdate(id: String, name: String?, nature: String, icon: String, type: String? = null, both: Boolean = false): RuleResult<String> =
        db.dryRun { update(id, name, nature, icon, type, both) }

    suspend fun checkDelete(id: String): RuleResult<String> = db.dryRun { delete(id) }

    /** FR-CAT-005, BR-CAT-006: hiding a category hides its subcategories; a subcategory shows only under a visible category. */
    suspend fun setVisibility(id: String, visible: Boolean): RuleResult<String> = safely("categories.visibility") {
        val time = clock.now()
        db.withTransaction {
            val current = db.ledger().category(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists")
            val parentVisible = current.parentId?.let { db.ledger().category(it)?.visible }
            when (val checked = Categories.checkVisibility(visible, parentVisible)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> Unit
            }
            db.ledger().setCategoryVisible(id, visible)
            if (!visible) db.ledger().hideSubcategories(id)
            outbox.enqueue("SetCategoryVisibility", id, buildJsonObject { put("id", id); put("visible", visible) }, time)
            RuleResult.ok(id)
        }
    }

    /**
     * FR-CAT-006, BR-CAT-004: refused while a transaction (deleted ones too) or planned payment on this
     * device uses it, or while it has subcategories; the detail tells which, and hiding is the way out.
     * Budgets are checked by the server.
     */
    suspend fun delete(id: String): RuleResult<String> = safely("categories.delete") {
        val time = clock.now()
        db.withTransaction {
            val category = db.ledger().category(id) ?: return@withTransaction RuleResult.rejected("BR-XCT-008", "the category no longer exists")
            val references = CategoryReferences(
                transactions = db.ledger().transactionsWithCategory(id) + db.debts().partsWithCategory(id),
                plannedPayments = db.ledger().plannedPaymentsWithCategory(id),
                budgets = db.ledger().budgetsOf("category", id).size.toLong(),
                subcategories = db.ledger().subcategoryCount(id),
            )
            when (val checked = Categories.checkDelete(references, isDefault = category.defaultKey != null)) {
                is RuleResult.Rejected -> return@withTransaction checked
                is RuleResult.Ok -> Unit
            }
            db.ledger().deleteCategory(id)
            outbox.enqueue("DeleteCategory", id, buildJsonObject { put("id", id) }, time)
            RuleResult.ok(id)
        }
    }

    /**
     * FR-CAT-007: for a new record of [type], the visible categories and subcategories whose name has every
     * fragment of [query] (BR-XCT-012), and, while nothing is typed, up to 5 most frequent (BR-CAT-005).
     * Hidden ones and those of the other type are never offered (BR-CAT-006, BR-CAT-008, BR-CAT-011).
     */
    fun observeChoices(type: String, query: String = "", today: () -> LocalDate = { LocalDate.now() }, zone: () -> ZoneId = { ZoneId.systemDefault() }): Flow<CategoryChoices> =
        db.ledger().observeCategoryQuery(
            SearchSql.query(
                "select c.* from category c left join category p on p.id = c.parentId", query, listOf(SearchSql.like("c.nameKey")),
                extra = "(c.bothTypes or c.type = ?) and c.visible and (p.id is null or p.visible)", extraArgs = listOf(type),
                orderBy = "coalesce(p.nameKey, c.nameKey), c.parentId is not null, c.nameKey",
            ),
        ).map { offered ->
            if (Search.fragments(query).isNotEmpty()) return@map CategoryChoices(emptyList(), offered)
            val day = today()
            val since = day.minusDays(Categories.MOST_FREQUENT_DAYS - 1).atStartOfDay(zone()).toInstant().toEpochMilli()
            val uses = db.ledger().categoryUses(type, since).map { CategoryUse(it.categoryId, Instant.ofEpochMilli(it.recordedAt).atZone(zone()).toLocalDate()) }
            val byId = offered.associateBy { it.id }
            CategoryChoices(Categories.mostFrequent(uses, byId.keys, day).mapNotNull(byId::get), offered)
        }
}

/** The categories offered for a record: the most frequent first, then all (FR-CAT-007). */
data class CategoryChoices(val mostFrequent: List<CategoryEntity>, val all: List<CategoryEntity>)
