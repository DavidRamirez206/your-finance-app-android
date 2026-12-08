package com.yourfinanceapp.app.transactions.domain

import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.rules.text.Search

/** What the history is narrowed to: words to search (BR-XCT-012) and, optionally, categories. */
data class HistoryFilter(val query: String = "", val categoryIds: Set<String> = emptySet())

/**
 * Filters the history (FR-TRX-013, FR-TRX-014). A transaction may have no category: transfers and debt
 * movements (BR-TRX-024, BR-DBT-010). Those are always listed without a filter, never match a category
 * filter and are searched by their note only.
 */
class TransactionHistory(private val names: DefaultCategoryNames) {
    fun filter(items: List<TransactionEntity>, categories: Map<String, CategoryEntity>, filter: HistoryFilter): List<TransactionEntity> {
        val byCategory = if (filter.categoryIds.isEmpty()) items else items.filter { it.categoryId != null && it.categoryId in filter.categoryIds }
        return Search.filter(byCategory, filter.query) { transaction ->
            listOf(transaction.note, transaction.categoryId?.let(categories::get)?.let(::nameOf))
        }
    }

    /** The name the user sees: their own, or the default one in the app's language. */
    fun nameOf(category: CategoryEntity): String? = category.name ?: category.defaultKey?.let(names::of)
}
