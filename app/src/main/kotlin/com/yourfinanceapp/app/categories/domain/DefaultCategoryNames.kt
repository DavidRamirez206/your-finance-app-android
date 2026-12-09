package com.yourfinanceapp.app.categories.domain

import android.content.Context
import android.content.res.Configuration
import com.yourfinanceapp.app.core.db.CategoryEntity
import java.util.Locale

/**
 * Names of the default categories in the app's current language (BR-CAT-007, ADR-0013). They are part of
 * the app, so categories can be shown and named without a connection.
 */
fun interface DefaultCategoryNames {
    /** The name of the default entry [defaultKey], or null when the app does not know that key. */
    fun of(defaultKey: String): String?

    /** Every name of the default entry, one per language of the app (BR-CAT-003). */
    fun inEveryLanguage(defaultKey: String): List<String> = listOfNotNull(of(defaultKey))

    /** A default category shows its catalog name; one the user created, its own. */
    fun nameOf(category: CategoryEntity): String? = category.defaultKey?.let(::of) ?: category.name
}

/**
 * Reads the names from the string resources `category_<default key>`, in the user's language when
 * [language] gives one (ADR-0013), otherwise in the device's.
 */
class ResourceCategoryNames(private val context: Context, private val language: () -> String? = { null }) : DefaultCategoryNames {
    override fun of(defaultKey: String): String? {
        val id = context.resources.getIdentifier(PREFIX + defaultKey, "string", context.packageName)
        if (id == 0) return null
        val wanted = language() ?: return context.getString(id)
        return inLanguage(wanted).getString(id)
    }

    private fun inLanguage(language: String): Context {
        val configuration = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return context.createConfigurationContext(configuration)
    }

    override fun inEveryLanguage(defaultKey: String): List<String> {
        val id = context.resources.getIdentifier(PREFIX + defaultKey, "string", context.packageName)
        if (id == 0) return emptyList()
        return LANGUAGES.map { language -> inLanguage(language).getString(id) }.distinct()
    }

    companion object {
        const val PREFIX = "category_"

        /** The languages of the app (SRC L267-269). */
        val LANGUAGES = listOf("en", "es")
    }
}
