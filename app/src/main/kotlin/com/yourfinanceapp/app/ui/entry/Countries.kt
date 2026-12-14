package com.yourfinanceapp.app.ui.entry

import java.util.Locale

/** A country with its name in the app's language (DEC-163). */
data class Country(val code: String, val name: String)

object Countries {
    /** Every ISO 3166 country, named in [language] and sorted by that name. */
    fun all(language: String): List<Country> {
        val locale = Locale.forLanguageTag(language)
        val collator = java.text.Collator.getInstance(locale)
        return Locale.getISOCountries().map { Country(it, Locale.Builder().setRegion(it).build().getDisplayCountry(locale)) }
            .sortedWith(compareBy(collator) { it.name })
    }

    fun name(code: String, language: String): String =
        if (code.isEmpty()) "" else Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.forLanguageTag(language))
}
