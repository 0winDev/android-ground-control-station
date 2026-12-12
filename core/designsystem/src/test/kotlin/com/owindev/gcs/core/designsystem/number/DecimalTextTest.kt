package com.owindev.gcs.core.designsystem.number

import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

@Tag("REQ-061")
class DecimalTextTest {

    private lateinit var write: (Double, Int, Locale) -> String

    @BeforeEach
    fun setUp() {
        write = ::decimalText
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

        val result = write(value, decimals, locale)

        result shouldBeEqualTo expected
    }
}
