package com.owindev.gcs.data.cot

import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.telemetry.GlobalPosition
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Writes a position as one Cursor on Target 2.0 XML event (REQ-069), field by field as ADR 0013's table says.
 * [installation] is this installation's random UUID, so the event's `uid` names no device.
 */
internal class CotEncoder(private val installation: UUID) {

    /** The event as of [now], the device's clock; its validity counts from when the position arrived. */
    fun encode(sendable: SendablePosition, callsign: CotCallsign, now: Instant): ByteArray {
        val position = sendable.position
        val start = now.minus(sendable.age.toJavaDuration())
        val stale = start.plus(VALIDITY.toJavaDuration())
        val height = sendable.ellipsoidAboveMsl?.let { decimal(position.altitudeMsl + it, places = 2) } ?: UNKNOWN
        val name = callsign.text.ifEmpty { "GCS-${sendable.systemId.value}" }
        return (
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<event version="2.0" uid="gcs-$installation-${sendable.systemId.value}" type="$TYPE" how="$HOW" """ +
                """time="${TIME.format(now)}" start="${TIME.format(start)}" stale="${TIME.format(stale)}">""" +
                """<point lat="${decimal(position.latitude, places = 7)}" """ +
                """lon="${decimal(position.longitude, places = 7)}" hae="$height" ce="$UNKNOWN" le="$UNKNOWN"/>""" +
                """<detail><contact callsign="${escaped(name)}"/>""" +
                """<track course="${decimal(courseOf(position), places = 1)}" """ +
                """speed="${decimal(speedOf(position), places = 2)}"/></detail></event>"""
            ).toByteArray()
    }

    /** From true north, rounded as it is written before it is brought under 360: 359.97 is 0.0, never 360.0. */
    private fun courseOf(position: GlobalPosition): Double {
        val degrees = Math.toDegrees(atan2(position.velocityEast, position.velocityNorth))
        return Math.floorMod(Math.round(degrees * TENTHS), FULL_TURN_TENTHS) / TENTHS
    }

    private fun speedOf(position: GlobalPosition): Double = with(position) {
        sqrt(velocityNorth * velocityNorth + velocityEast * velocityEast + velocityDown * velocityDown)
    }

    // Never the device's locale: a Spanish one writes a decimal comma.
    private fun decimal(value: Double, places: Int): String = String.format(Locale.ROOT, "%.${places}f", value)

    private fun escaped(text: String): String = buildString {
        text.forEach { append(ESCAPES[it] ?: it) }
    }

    companion object {
        /** ATAK greys the marker 1.5 times this after the last event (ADR 0013). */
        val VALIDITY = 3.seconds

        /** A friendly rotary-wing drone. */
        private const val TYPE = "a-f-A-M-H-Q"

        /** Machine generated and fused: the position is the EKF's. */
        private const val HOW = "m-f"

        /** The schema's own value for a height or an error that is not known. */
        private const val UNKNOWN = "9999999.0"

        private const val TENTHS = 10.0
        private const val FULL_TURN_TENTHS = 3600L

        private val TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

        private val ESCAPES =
            mapOf('&' to "&amp;", '<' to "&lt;", '>' to "&gt;", '"' to "&quot;", '\'' to "&apos;")
    }
}
