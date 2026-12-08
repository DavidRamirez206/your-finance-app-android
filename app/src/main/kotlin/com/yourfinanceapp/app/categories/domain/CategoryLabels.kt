package com.yourfinanceapp.app.categories.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.rules.text.TextKey

/**
 * The search key of every default category follows its name in the app's current language (BR-CAT-007,
 * BR-XCT-012). Run after each download and when the user changes the language.
 */
class CategoryLabels(private val db: AppDatabase, private val names: DefaultCategoryNames) {
    suspend fun refresh() {
        for (category in db.ledger().categories()) {
            val key = (category.name ?: category.defaultKey?.let(names::of))?.let(TextKey::of)
            if (key != category.nameKey) db.ledger().upsertCategoryRow(category.copy(nameKey = key))
        }
    }
}
