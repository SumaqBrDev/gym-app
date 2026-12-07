package com.stratai.gym.saas.core.i18n

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** English is the default; Spanish and Brazilian Portuguese must define exactly the same keys. */
class StringParityTest {
    private val folders = listOf("values", "values-es", "values-pt-rBR")

    private fun strings(folder: String): Map<String, String> {
        val file = File("src/main/res/$folder/strings.xml")
        assertTrue("${file.path} is missing", file.exists())
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate { nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent }
    }

    @Test
    fun `the three languages define identical key sets`() {
        val default = strings("values").keys
        assertTrue(default.isNotEmpty())
        folders.drop(1).forEach { assertEquals("keys of $it", default, strings(it).keys) }
    }

    @Test
    fun `no translation is blank`() {
        folders.forEach { folder -> strings(folder).forEach { (key, value) -> assertFalse("$folder/$key is blank", value.isBlank()) } }
    }

    @Test
    fun `format placeholders match across languages`() {
        val placeholder = Regex("""%\d+\$[sd]""")
        val default = strings("values")
        folders.drop(1).forEach { folder ->
            strings(folder).forEach { (key, value) ->
                assertEquals("$folder/$key", placeholder.findAll(default.getValue(key)).map { it.value }.toList(), placeholder.findAll(value).map { it.value }.toList())
            }
        }
    }
}
