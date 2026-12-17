package com.owindev.gcs.feature.hud

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/** Signing proves who wrote a frame and nothing else: no text about it may promise privacy or safety. */
@Tag("REQ-068")
@Tag("REQ-006")
class SigningWordsTest {

    private lateinit var texts: Map<String, Map<String, String>>

    @BeforeEach
    fun setUp() {
        texts = listOf("values", "values-es").associateWith(::signingTexts)
    }

    @Test
    fun `GIVEN the texts about signing WHEN read in both languages THEN none promises privacy or safety`() {
        val all = texts.flatMap { (language, strings) -> strings.map { (name, text) -> "$language/$name: $text" } }

        val result = all.filter { PROMISES.containsMatchIn(it.substringAfter(": ")) }

        result.shouldBeEmpty()
    }

    @Test
    fun `GIVEN a vehicle that is not shown WHEN it is told why THEN the text sends to the transmitter`() {
        val told = texts.values.flatMap { strings -> strings.filterKeys(NOT_SHOWN::containsMatchIn).values }

        val result = told.filterNot { "transmitter" in it || "emisora" in it }

        told.size shouldBeEqualTo 12
        result.shouldBeEmpty()
    }

    @Test
    fun `GIVEN a signing clock behind WHEN it is told THEN no text promises that the GPS will fix it`() {
        val result = texts.values.flatMap { it.values }.filter { it.contains("gps", ignoreCase = true) }

        result.shouldBeEmpty()
    }

    @Test
    fun `GIVEN the code that says it WHEN reading the texts they use THEN every one is checked here`() {
        val used = Regex("""R\.string\.(\w+)""").findAll(
            SOURCES.joinToString {
                File(it).readText()
            },
        ).map { it.groupValues[1] }.toSet()

        val result = texts.values.map { (used - NO_VALUE).sorted() == it.keys.sorted() }

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN words that promise too much WHEN checked THEN each is caught`() {
        val words = listOf("Secure", "Safe link", "Protected", "Encrypted", "Private", "Enlace seguro", "Protegido") +
            listOf("Cifrado", "Encriptado", "Privado", "Seguridad", "Confidencial")

        val result = words.filterNot(PROMISES::containsMatchIn)

        result.shouldBeEmpty()
    }

    private fun signingTexts(folder: String): Map<String, String> {
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/strings.xml"))
            .getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent }
            .filterKeys { it.startsWith("hud_signing_") }
    }

    private companion object {
        val SOURCES = listOf("HudLinkSecurity.kt", "SecurityLine.kt")
            .map { "src/main/kotlin/com/owindev/gcs/feature/hud/$it" }
        const val NO_VALUE = "hud_no_value"
        val NOT_SHOWN = Regex("^hud_signing_(hidden_.*|clock_behind|key_unreadable_effect)$")
        val PROMISES = Regex(
            "secur|safe|protect|encrypt|privat|privac|confiden|segur|proteg|protec|cifra|encript|privad|a salvo",
            RegexOption.IGNORE_CASE,
        )
    }
}
