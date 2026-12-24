package com.owindev.gcs.core.domain.cot

import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-071")
class CotCallsignTest {

    private lateinit var callsigns: CotCallsign.Companion

    @BeforeEach
    fun setUp() {
        callsigns = CotCallsign
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "HALCON 1", "<A&B> \"\u00F1\" 'x'", "\uD83D\uDE00", "12345678901234567890123456789012"])
    fun `GIVEN a callsign of at most 32 characters WHEN setting it THEN is taken as written`(text: String) {
        val result = callsigns.of(text)

        result?.text shouldBeEqualTo text
    }

    @Test
    fun `GIVEN a callsign of 33 characters WHEN setting it THEN is refused`() {
        val result = callsigns.of("123456789012345678901234567890123")

        result.shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "A\u0000B", "A\nB", "A\u001BB", "A\u007FB", "A\u0085B", "A\uD83DB", "A\uDE00B", "A\uFFFEB",
            "A\uFFFFB",
        ],
    )
    fun `GIVEN a callsign with a control character or one XML cannot hold WHEN setting it THEN is refused`(
        text: String,
    ) {
        val result = callsigns.of(text)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a callsign with spaces around it WHEN setting it THEN loses them`() {
        val result = callsigns.of("  HALCON ")

        result?.text shouldBeEqualTo "HALCON"
    }
}
