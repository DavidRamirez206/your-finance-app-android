package com.yourfinanceapp.app.core

import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** BR-XCT-017: every text the app shows is plain words in both languages, never a code. */
class MessagesTest {
    private val unreadable = listOf(
        Regex("[0-9a-f]{8}-[0-9a-f]{4}-"),
        Regex("\\b(BR|FR|AC|DEC|NFR)-[A-Z]{3}"),
        Regex("\\b(null|true|false)\\b"),
        Regex("[{}<>_]"),
        Regex("Exception|error\\.", RegexOption.IGNORE_CASE),
    )

    private fun texts(folder: String): Map<String, String> {
        val res = File("src/main/res/$folder")
        return res.listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { file ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) as Element }
                .filter { it.getAttribute("translatable") != "false" }
                .map { it.getAttribute("name") to it.textContent }
        }.toMap()
    }

    @Test
    fun `AC-XCT-011-03 no codes in any message`() {
        val english = texts("values")
        val spanish = texts("values-es")
        assertEquals(english.keys, spanish.keys)
        for ((name, text) in english + spanish.mapKeys { "es:${it.key}" }) {
            assertTrue(text.isNotBlank(), name)
            for (pattern in unreadable) assertTrue(pattern.find(text) == null, "$name \"$text\" matches $pattern")
        }
    }
}
