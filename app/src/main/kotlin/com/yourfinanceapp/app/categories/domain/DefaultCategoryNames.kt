package com.yourfinanceapp.app.categories.domain

import android.content.Context
import com.yourfinanceapp.app.core.db.CategoryEntity

/**
 * Names of the default categories in the app's current language (BR-CAT-007, ADR-0013). They are part of
 * the app, so categories can be shown and named without a connection.
 */
fun interface DefaultCategoryNames {
    /** The name of the default entry [defaultKey], or null when the app does not know that key. */
    fun of(defaultKey: String): String?

    /** A default category shows its catalog name; one the user created, its own. */
    fun nameOf(category: CategoryEntity): String? = category.defaultKey?.let(::of) ?: category.name
}

/** Reads the names from the string resources `category_<default key>`. */
class ResourceCategoryNames(private val context: Context) : DefaultCategoryNames {
    override fun of(defaultKey: String): String? {
        val id = context.resources.getIdentifier(PREFIX + defaultKey, "string", context.packageName)
        return if (id == 0) null else context.getString(id)
    }

    companion object {
        const val PREFIX = "category_"
    }
}
