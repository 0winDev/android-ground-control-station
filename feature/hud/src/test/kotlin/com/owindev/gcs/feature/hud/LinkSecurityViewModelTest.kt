package com.owindev.gcs.feature.hud

import app.cash.turbine.test
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurity
import com.owindev.gcs.core.domain.signing.LinkSecurityRepository
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.testing.MainDispatcherExtension
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-068")
class LinkSecurityViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val security = MutableStateFlow(SIGNED)
    private val repository: LinkSecurityRepository = mockk()

    private lateinit var viewModel: LinkSecurityViewModel

    @BeforeEach
    fun setUp() {
        every { repository.security } returns security
        viewModel = LinkSecurityViewModel(repository)
    }

    @Test
    fun `GIVEN a signed link WHEN nobody has looked for 5 s THEN signed is not remembered`() = runTest {
        viewModel.security.test { skipItems(1) }
        advanceTimeBy(5.seconds)
        runCurrent()

        val result = viewModel.security.value

        result shouldBeEqualTo LinkSecurity.UNKNOWN
    }

    @Test
    fun `GIVEN a replay on screen WHEN the live link is signed THEN nothing is said of its signature`() {
        val vehicle = VehicleStatus(systemId = 1, flightMode = FlightMode.Named("Loiter"), armed = false)
        val live = HudUiState.Connected(vehicle, port = 14550, datagramCount = 1, otherVehicles = emptyList())
        val lost = HudUiState.LinkLost(vehicle, sinceLastHeartbeat = 4.seconds, otherVehicles = emptyList())
        val shown = listOf(live, live.copy(port = null), lost, lost.copy(recorded = true))

        val result = shown.map { SIGNED.over(it, replaying = false) } +
            SIGNED.over(live, replaying = true)

        result shouldBeEqualTo listOf(
            SIGNED,
            LinkSecurity.UNKNOWN,
            SIGNED,
            LinkSecurity.UNKNOWN,
            LinkSecurity.UNKNOWN,
        )
    }

    private companion object {
        val SIGNED = LinkSecurity(LinkSecurityStatus.SIGNED, rejection = FrameRejection.UNSIGNED)
    }
}
