package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.alert.AlertLevel
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurity
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus
import com.owindev.gcs.core.domain.vehicle.FlightMode
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-068")
class SecurityLineTest {

    private lateinit var states: List<HudUiState>

    @BeforeEach
    fun setUp() {
        states = listOf(CONNECTED, WAITING, LOST, FAILED)
    }

    @Test
    fun `GIVEN nothing to warn of WHEN the link is signed or not THEN only the chip speaks`() {
        val quiet = LinkSecurityStatus.entries - LinkSecurityStatus.KEY_UNREADABLE

        val result = quiet.flatMap { status -> states.flatMap { securityLinesOf(LinkSecurity(status), it) } }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN each reason WHEN frames are rejected THEN it is told for what the screen shows`() {
        val result = FrameRejection.entries.associateWith { reason ->
            textsOf(NOTHING_VERIFIED.copy(rejection = reason))
        }

        result shouldBeEqualTo mapOf(
            FrameRejection.BAD_SIGNATURE to listOf(
                listOf(R.string.hud_signing_rejected_bad_signature),
                listOf(R.string.hud_signing_hidden_bad_signature),
                listOf(R.string.hud_signing_lost_bad_signature),
                emptyList(),
            ),
            FrameRejection.UNSIGNED to listOf(
                listOf(R.string.hud_signing_rejected_unsigned),
                listOf(R.string.hud_signing_hidden_unsigned),
                listOf(R.string.hud_signing_lost_unsigned),
                emptyList(),
            ),
            FrameRejection.REPEATED to listOf(
                listOf(R.string.hud_signing_rejected_repeated),
                listOf(R.string.hud_signing_hidden_repeated),
                listOf(R.string.hud_signing_lost_repeated),
                emptyList(),
            ),
            FrameRejection.TOO_MANY_STREAMS to listOf(
                listOf(R.string.hud_signing_rejected_streams),
                listOf(R.string.hud_signing_hidden_streams),
                listOf(R.string.hud_signing_lost_streams),
                emptyList(),
            ),
        )
    }

    @Test
    fun `GIVEN a vehicle whose clock is behind WHEN it is not shown or lost THEN it is told before any rejection`() {
        val security = NOTHING_VERIFIED.copy(clockBehind = true, rejection = FrameRejection.UNSIGNED)

        val result = textsOf(security)

        result shouldBeEqualTo listOf(
            listOf(R.string.hud_signing_rejected_unsigned),
            listOf(R.string.hud_signing_clock_behind, R.string.hud_signing_hidden_unsigned),
            listOf(R.string.hud_signing_lost_clock_behind),
            emptyList(),
        )
    }

    @Test
    fun `GIVEN a key that cannot be read WHEN no vehicle is heard THEN what it means is told`() {
        val result = textsOf(LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE))

        result shouldBeEqualTo listOf(
            emptyList(),
            listOf(R.string.hud_signing_key_unreadable_effect),
            listOf(R.string.hud_signing_lost_key_unreadable),
            listOf(R.string.hud_signing_key_unreadable_effect),
        )
    }

    @Test
    fun `GIVEN a waiting key WHEN the link is not lost THEN it is told as a notice, the rest as cautions`() {
        val security = NOTHING_VERIFIED.copy(keyWaiting = true, rejection = FrameRejection.BAD_SIGNATURE)

        val result = states.map { state -> securityLinesOf(security, state).map { it.level } }

        result shouldBeEqualTo listOf(
            listOf(AlertLevel.CAUTION, AlertLevel.ADVISORY),
            listOf(AlertLevel.CAUTION, AlertLevel.ADVISORY),
            listOf(AlertLevel.CAUTION),
            emptyList(),
        )
    }

    private fun textsOf(security: LinkSecurity) =
        states.map { state -> securityLinesOf(security, state).map { it.text } }

    private companion object {
        val NOTHING_VERIFIED = LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED)
        val VEHICLE = VehicleStatus(systemId = 1, flightMode = FlightMode.Named("Loiter"), armed = false)
        val CONNECTED = HudUiState.Connected(VEHICLE, port = 14550, datagramCount = 1, otherVehicles = emptyList())
        val WAITING = HudUiState.WaitingForVehicle(port = 14550, datagramCount = 1, linkUnstable = false)
        val LOST = HudUiState.LinkLost(VEHICLE, sinceLastHeartbeat = 4.seconds, otherVehicles = emptyList())
        val FAILED = HudUiState.LinkError
    }
}
