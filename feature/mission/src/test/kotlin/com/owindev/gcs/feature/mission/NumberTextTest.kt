package com.owindev.gcs.feature.mission

import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-061")
class NumberTextTest {

    private lateinit var read: (String, Int) -> Double?

    @BeforeEach
    fun setUp() {
        read = ::numberOf
    }

    @ParameterizedTest
    @CsvSource("35, 35.0", "'35,5', 35.5", "35.5, 35.5", "'35,', 35.0", "' 7 ', 7.0", "007, 7.0", "1.23, 1.23")
    fun `GIVEN digits with a comma or a point WHEN read THEN it is that number`(text: String, expected: Double) {
        val typed = text

        val result = read(typed, 2)

        result shouldBeEqualTo expected
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["", " ", "-5", "+5", ".5", "1.2.3", "1,234.5", "1e3", "NaN", "Infinity", "5 m", "\u0663", "1.234"],
    )
    fun `GIVEN anything else WHEN read THEN it is no number`(text: String) {
        val typed = text

        val result = read(typed, 2)

        result shouldBeEqualTo null
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.000", "1,000", "7,", "7.0"])
    fun `GIVEN a separator WHEN reading a number without decimals THEN it is no number`(text: String) {
        val typed = text

        val result = read(typed, 0)

        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN digits alone WHEN reading a number without decimals THEN it is that number`() {
        val typed = "1000"

        val result = read(typed, 0)

        result shouldBeEqualTo 1000.0
    }

    @ParameterizedTest
    @CsvSource(
        "30.0, 2, es, 30",
        "30.5, 2, es, '30,5'",
        "30.5, 2, en, 30.5",
        "100.0, 0, en, 100",
        "0.0, 7, en, 0",
        "35.36326214, 7, en, 35.3632621",
        "0.0000001, 7, en, 0.0000001",
        "30.5, 2, ar-EG, 30.5",
    )
    fun `GIVEN a value WHEN written THEN it has the locale's separator and no trailing zeros`(
        value: Double,
        decimals: Int,
        language: String,
        expected: String,
    ) {
        val locale = Locale.forLanguageTag(language)

        val result = textOf(value, decimals, locale)

        result shouldBeEqualTo expected
    }
}
