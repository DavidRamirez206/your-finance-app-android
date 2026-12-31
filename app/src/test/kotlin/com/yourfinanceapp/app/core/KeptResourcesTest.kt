package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.categories.domain.ResourceCategoryNames
import com.yourfinanceapp.app.ui.components.IconResources
import com.yourfinanceapp.app.ui.feedback.SoundEvent
import com.yourfinanceapp.rules.icon.IconCatalog
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the app looks for by its name is out of sight for the optimizer of the package of Google Play, which removes it unless
 * `res/raw/keep.xml` names it. No other test misses it, because they run on the app before it is optimized.
 */
class KeptResourcesTest {
    private val kept = Regex("@([a-z]+)/([a-z0-9_*]+)").findAll(File("src/main/res/raw/keep.xml").readText())
        .map { it.groupValues[1] to Regex(it.groupValues[2].replace("*", ".*")) }.toList()

    private fun assertKept(type: String, names: Collection<String>) {
        assertTrue(names.isNotEmpty(), "something of type $type to look for")
        assertEquals(emptyList(), names.filterNot { name -> kept.any { (of, pattern) -> of == type && pattern.matches(name) } }, "missing in res/raw/keep.xml")
    }

    private fun stringNames() = File("src/main/res/values").listFiles().orEmpty()
        .flatMap { file -> Regex("<string name=\"([^\"]+)\"").findAll(file.readText()).map { it.groupValues[1] } }

    @Test
    fun `BR-CAT-007 the names of the default categories stay in the package`() =
        assertKept("string", stringNames().filter { it.startsWith(ResourceCategoryNames.PREFIX) })

    @Test
    fun `BR-XCT-015 the icons of every key stay in the package, neutral and feminine`() =
        assertKept("drawable", IconCatalog.allKeys.flatMap { key ->
            val feminine = IconCatalog.resourceName(key, feminine = true)
            listOf(IconCatalog.resourceName(key, feminine = false), feminine, feminine + IconResources.ACCENT)
        })

    @Test
    fun `ADR-0034 every sound stays in the package`() = assertKept("raw", SoundEvent.entries.map { it.file })

    @Test
    fun `FR-AUT-015 the client that signs in with Google stays in the package`() = assertKept("string", listOf("default_web_client_id"))

    @Test
    fun `ADR-0006 nothing else is looked for by its name`() {
        val places = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" && "getIdentifier(" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("DefaultCategoryNames.kt", "AppIcon.kt", "Feedback.kt", "FirebaseIdentity.kt"), places, "a new place needs its line in res/raw/keep.xml and its test here")
    }
}
