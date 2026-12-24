package com.owindev.gcs.data.cot

import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.testing.readFixture
import java.time.Instant
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Duration.Companion.milliseconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Against the events `tools/fixtures/cot_fixtures.py` writes and validates with MITRE's schemas. */
@Tag("REQ-069")
class CotEncoderTest {

    private val deviceLocale: Locale = Locale.getDefault()

    private lateinit var encoder: CotEncoder

    @BeforeEach
    fun setUp() {
        encoder = CotEncoder(INSTALLATION)
    }

    @AfterEach
    fun tearDown() {
        Locale.setDefault(deviceLocale)
    }

    @Test
    fun `GIVEN a flying vehicle WHEN encoding it THEN is the reference event`() {
        val expected = event("flying")

        val result = encoder.encode(FLYING_NOW, CotCallsign.DEFAULT, NOW)

        String(result) shouldBeEqualTo expected
    }

    @Test
    fun `GIVEN a Spanish device WHEN encoding THEN the numbers keep their decimal point`() {
        Locale.setDefault(Locale.forLanguageTag("es-ES"))

        val result = encoder.encode(FLYING_NOW, CotCallsign.DEFAULT, NOW)

        String(result) shouldBeEqualTo event("flying")
    }

    @Test
    fun `GIVEN a device with Arabic digits WHEN encoding THEN the digits stay ASCII`() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))

        val result = encoder.encode(FLYING_NOW, CotCallsign.DEFAULT, NOW)

        String(result) shouldBeEqualTo event("flying")
    }

    @Test
    fun `GIVEN a still vehicle with no ellipsoid height WHEN encoding it THEN its height is unknown and course 0`() {
        val still = FLYING.copy(
            latitude = -35.363262,
            longitude = 149.165237,
            altitudeMsl = 603.0,
            velocityNorth = 0.0,
            velocityEast = 0.0,
            velocityDown = 0.0,
        )
        val sendable = SendablePosition(SystemId(255), still, AGE, ellipsoidAboveMsl = null)

        val result = encoder.encode(sendable, CotCallsign.DEFAULT, NOW)

        String(result) shouldBeEqualTo event("hovering-height-unknown")
    }

    @Test
    fun `GIVEN a callsign with XML's characters and a course of 359 point 97 WHEN encoding THEN both stay valid`() {
        val result = encoder.encode(ESCAPED_NOW, checkNotNull(CotCallsign.of(CALLSIGN)), NOW)

        String(result) shouldBeEqualTo event("callsign-to-escape")
    }

    @Test
    fun `GIVEN a callsign with XML's characters WHEN an XML parser reads the event THEN gives the callsign back`() {
        val event = encoder.encode(ESCAPED_NOW, checkNotNull(CotCallsign.of(CALLSIGN)), NOW)

        val result = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(event.inputStream())

        result.getElementsByTagName("contact").item(0).attributes.getNamedItem("callsign").nodeValue
            .shouldBeEqualTo(CALLSIGN)
    }

    private fun event(name: String): String = String(readFixture("cot/$name.xml")).trimEnd()

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-24T10:00:00.250Z")
        val AGE = 400.milliseconds
        val FLYING_NOW = SendablePosition(SystemId(1), FLYING, AGE, ELLIPSOID_ABOVE_MSL)
        const val CALLSIGN = "<A&B> \"\u00F1\" 'x' \uD83D\uDE00"
        val ESCAPED_NOW = SendablePosition(
            SystemId(7),
            FLYING.copy(
                latitude = -0.0000001,
                longitude = 0.0000001,
                altitudeMsl = -1.5,
                velocityNorth = 200.0,
                velocityEast = -0.09,
                velocityDown = 0.0,
            ),
            AGE,
            ellipsoidAboveMsl = -32.0,
        )
    }
}
