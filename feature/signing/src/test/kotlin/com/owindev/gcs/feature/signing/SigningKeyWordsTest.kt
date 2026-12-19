package com.owindev.gcs.feature.signing

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/** Signing proves who wrote a frame and nothing else: no text of the key screen may promise privacy or safety. */
@Tag("REQ-067")
@Tag("REQ-006")
class SigningKeyWordsTest {

    private lateinit var texts: Map<String, Map<String, String>>

    @BeforeEach
    fun setUp() {
        texts = listOf("values", "values-es").associateWith(::screenTexts)
    }

    @Test
    fun `GIVEN the key screen's texts WHEN read in both languages THEN none promises privacy or safety`() {
        val all = texts.flatMap { (language, strings) -> strings.map { (name, text) -> "$language/$name: $text" } }

        val result = all.filter { PROMISES.containsMatchIn(it.substringAfter(": ")) }

        result.shouldBeEmpty()
    }

    @Test
    fun `GIVEN both languages WHEN their texts are listed THEN each has the same names`() {
        val names = texts.values.map { it.keys.sorted() }

        val result = names.distinct().size

        result shouldBeEqualTo 1
    }

    private fun screenTexts(folder: String): Map<String, String> {
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml"))
            .getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent }
    }

    private companion object {
        val PROMISES = Regex(
            "secur|safe|protect|encrypt|privat|privac|confiden|segur|proteg|protec|cifra|encript|privad|a salvo",
            RegexOption.IGNORE_CASE,
        )
    }
}
