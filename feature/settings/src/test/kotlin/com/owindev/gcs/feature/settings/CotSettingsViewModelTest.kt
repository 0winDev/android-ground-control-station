package com.owindev.gcs.feature.settings

import app.cash.turbine.test
import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotOutputRepository
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.domain.cot.CotSettingsRepository
import com.owindev.gcs.core.domain.cot.CotStopReason
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import com.owindev.gcs.core.testing.MainDispatcherExtension
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@Tag("REQ-071")
class CotSettingsViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val settings = FakeSettings()
    private val output = MutableStateFlow<CotOutputState>(CotOutputState.Off)
    private val outputs: CotOutputRepository = mockk()
    private val route = MutableStateFlow<VehicleRoute?>(null)
    private val routes: CommandRouteRepository = mockk()

    private lateinit var viewModel: CotSettingsViewModel

    @BeforeEach
    fun setUp() {
        every { outputs.state } returns output
        every { routes.route } returns route
        viewModel = CotSettingsViewModel(settings, routes, outputs)
    }

    @Test
    fun `GIVEN a fresh install WHEN opening the settings THEN is off with ATAK's port and nothing else`() {
        val result = viewModel.state.value

        result shouldBeEqualTo CotSettingsUiState(on = false, output = CotOutputState.Off)
        viewModel.typed shouldBeEqualTo typed(address = "", port = "4242", callsign = "")
    }

    @Test
    fun `GIVEN an output set before WHEN opening the settings THEN shows it as it was kept`() {
        settings.settings.value = SET

        val result = CotSettingsViewModel(settings, routes, outputs)

        result.state.value.on shouldBeEqualTo true
        result.typed shouldBeEqualTo typed(address = ADDRESS, port = "6969", callsign = "HALCON")
    }

    @Test
    fun `GIVEN a destination and a callsign typed WHEN turning it on THEN all are saved, without the spaces around`() {
        type(address = " $ADDRESS ", port = "6969 ", callsign = " HALCON ")

        viewModel.onTurnOn()
        val result = settings.saved

        result shouldBeEqualTo listOf(SET)
        viewModel.typed shouldBeEqualTo typed(address = ADDRESS, port = "6969", callsign = "HALCON")
    }

    @Test
    fun `GIVEN fields typed WHEN it is not turned on THEN nothing is saved`() {
        type(address = ADDRESS, port = "6969", callsign = "HALCON")

        val result = settings.saved

        result.shouldBeEmpty()
    }

    @Test
    fun `GIVEN each field wrong by itself WHEN turning it on THEN only that one is refused and nothing is saved`() =
        runTest {
            val wrong = listOf(
                Triple("atak.local", "4242", ""),
                Triple("239.2.3.1", "4242", ""),
                Triple(ADDRESS, "0", ""),
                Triple(ADDRESS, "65536", ""),
                Triple(ADDRESS, "", ""),
                Triple(ADDRESS, "4242", "A".repeat(33)),
            )

            val result = wrong.map { (address, port, callsign) -> refusedFor(address, port, callsign) }

            result shouldBeEqualTo listOf(
                setOf(CotRefusal.ADDRESS),
                setOf(CotRefusal.ADDRESS),
                setOf(CotRefusal.PORT),
                setOf(CotRefusal.PORT),
                setOf(CotRefusal.PORT),
                setOf(CotRefusal.CALLSIGN),
            )
            settings.saved.shouldBeEmpty()
        }

    @Test
    fun `GIVEN every field wrong WHEN turning it on THEN all are refused at once`() = runTest {
        val result = refusedFor(address = "", port = "x", callsign = "A\u0007")

        result shouldBeEqualTo setOf(CotRefusal.ADDRESS, CotRefusal.PORT, CotRefusal.CALLSIGN)
    }

    @Test
    fun `GIVEN the vehicle's own address and port WHEN turning it on THEN is refused and not saved`() = runTest {
        route.value = routeOn(ADDRESS, port = 4242)

        val result = refusedFor(ADDRESS, "4242", callsign = "")

        result shouldBeEqualTo setOf(CotRefusal.VEHICLE_ADDRESS)
        settings.saved.shouldBeEmpty()
    }

    @Test
    fun `GIVEN the vehicle's address with another port WHEN turning it on THEN is saved`() {
        route.value = routeOn(ADDRESS, port = 14550)
        type(address = ADDRESS, port = "6969", callsign = "HALCON")

        viewModel.onTurnOn()
        val result = settings.saved

        result shouldBeEqualTo listOf(SET)
    }

    @Test
    fun `GIVEN refused fields WHEN typing in each THEN only its own refusals go`() = runTest {
        val afterPort = refusedAfterTyping(CotField.PORT, address = "", port = "x", callsign = "A\u0007")
        val afterAddress = refusedAfterTyping(CotField.ADDRESS, address = "", port = "x", callsign = "A\u0007")
        route.value = routeOn(ADDRESS, port = 4242)
        val movedPort = refusedAfterTyping(CotField.PORT, address = ADDRESS, port = "4242", callsign = "")

        val result = listOf(afterPort, afterAddress, movedPort)

        result shouldBeEqualTo listOf(
            setOf(CotRefusal.ADDRESS, CotRefusal.CALLSIGN),
            setOf(CotRefusal.PORT, CotRefusal.CALLSIGN),
            emptySet(),
        )
    }

    @Test
    fun `GIVEN the output on WHEN typing THEN the fields stay as they are`() {
        settings.settings.value = SET

        viewModel.onTyping(CotField.ADDRESS, "10.0.0.1")
        val result = viewModel.typed.texts[CotField.ADDRESS]

        result shouldBeEqualTo ""
    }

    @Test
    fun `GIVEN the output on WHEN turning it off THEN its destination and callsign stay stored`() {
        settings.settings.value = SET

        viewModel.onTurnOff()
        val result = settings.saved

        result shouldBeEqualTo listOf(SET.copy(enabled = false))
    }

    @Test
    fun `GIVEN a storage that fails WHEN turning it off and off again once it works THEN says so until it is kept`() =
        runTest {
            settings.settings.value = SET
            viewModel.state.test { cancelAndIgnoreRemainingEvents() }
            settings.keeps = false
            viewModel.onTurnOff()
            val failed = shown().notKept
            settings.keeps = true
            viewModel.onTurnOff()

            val result = listOf(failed, shown().notKept)

            result shouldBeEqualTo listOf(true, false)
        }

    @Test
    fun `GIVEN what the output does WHEN it changes THEN the settings say each state`() = runTest {
        val states = listOf(CotOutputState.WaitingForPosition, CotOutputState.Sending, CotOutputState.NotSent) +
            CotStopReason.entries.map(CotOutputState::Stopped)

        val result = states.map {
            output.value = it
            shown().output
        }

        result shouldBeEqualTo states
    }

    @Test
    fun `GIVEN an output enabled without a valid destination WHEN opening the settings THEN is shown off`() = runTest {
        settings.settings.value = CotSettings(enabled = true)

        val result = shown().on

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN what was typed WHEN printing it THEN nothing of it shows`() {
        type(address = ADDRESS, port = "6969", callsign = "HALCON")

        val result = viewModel.typed.toString()

        result shouldBeEqualTo "CotTyped(hidden)"
    }

    private fun type(address: String, port: String, callsign: String) {
        viewModel.onTyping(CotField.ADDRESS, address)
        viewModel.onTyping(CotField.PORT, port)
        viewModel.onTyping(CotField.CALLSIGN, callsign)
    }

    private suspend fun refusedFor(address: String, port: String, callsign: String): Set<CotRefusal> {
        type(address, port, callsign)
        viewModel.onTurnOn()
        return shown().refused
    }

    private suspend fun refusedAfterTyping(
        field: CotField,
        address: String,
        port: String,
        callsign: String,
    ): Set<CotRefusal> {
        refusedFor(address, port, callsign)
        viewModel.onTyping(field, "1")
        return shown().refused
    }

    private suspend fun shown(): CotSettingsUiState {
        lateinit var last: CotSettingsUiState
        viewModel.state.test { last = expectMostRecentItem() }
        return last
    }

    private class FakeSettings : CotSettingsRepository {

        override val settings = MutableStateFlow(CotSettings())
        val saved = mutableListOf<CotSettings>()
        var keeps = true

        override suspend fun save(settings: CotSettings): Boolean {
            saved += settings
            this.settings.value = settings
            return keeps
        }
    }

    private companion object {
        const val ADDRESS = "192.168.1.20"
        val SET = CotSettings(
            enabled = true,
            destination = CotDestination.of(ADDRESS, 6969),
            callsign = checkNotNull(CotCallsign.of("HALCON")),
        )

        fun typed(address: String, port: String, callsign: String) = CotTyped(
            mapOf(CotField.ADDRESS to address, CotField.PORT to port, CotField.CALLSIGN to callsign),
        )

        fun routeOn(host: String, port: Int) = VehicleRoute(
            key = CommandKey(SystemId(1), connection = 1),
            pinned = RouteAddress(host, port),
            heard = emptyMap(),
        )
    }
}
