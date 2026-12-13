package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SaveResult
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.testing.MainDispatcherExtension
import com.owindev.gcs.core.testing.coVerifyNever
import com.owindev.gcs.core.testing.coVerifyOnce
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-061")
class MissionSettingsTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val routes: SavedRouteRepository = mockk()
    private val telemetry: TelemetryRepository = mockk()
    private val draft = RouteDraft(routes)

    private lateinit var viewModel: MissionViewModel

    @BeforeEach
    fun setUp() {
        every { telemetry.activeTelemetry } returns MutableStateFlow(null)
        viewModel = MissionViewModel(draft, telemetry)
    }

    @Test
    fun `GIVEN a name and a radius typed WHEN applied THEN the route takes both and the settings close`() {
        type(name = " North field ", radius = "250,5")

        viewModel.settings.onApply()
        val result = draft.state.value

        result.name shouldBeEqualTo NAME
        result.route.geofenceRadiusMetres shouldBeEqualTo 250.5
        viewModel.settings.typed shouldBeEqualTo null
    }

    @Test
    fun `GIVEN only a radius typed WHEN applied THEN the route stays without a name`() {
        type(radius = "300")

        viewModel.settings.onApply()
        val result = draft.state.value

        result.name shouldBeEqualTo null
        result.route.geofenceRadiusMetres shouldBeEqualTo 300.0
    }

    @Test
    fun `GIVEN only a name typed WHEN applied THEN the radius stays`() {
        draft.state.value = MissionUiState(route = MissionUiState().route.copy(geofenceRadiusMetres = 123.456))
        type(name = "North field")

        viewModel.settings.onApply()
        val result = draft.state.value

        result.name shouldBeEqualTo NAME
        result.route.geofenceRadiusMetres shouldBeEqualTo 123.456
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "500.01", "100.001", "-5", "", "NaN", "1.000,5"])
    fun `GIVEN a radius out of its limits WHEN applied with a name THEN neither is and the radius says so`(
        radius: String,
    ) {
        type(name = "North field", radius = radius)

        viewModel.settings.onApply()
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState()
        viewModel.settings.typed shouldBeEqualTo
            TypedSettings(name = "North field", radius = radius, refused = setOf(SettingField.RADIUS))
    }

    @Test
    fun `GIVEN a blank name and a valid radius WHEN applied THEN neither is and the name says so`() {
        type(name = " ", radius = "300")

        viewModel.settings.onApply()
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState()
        viewModel.settings.typed shouldBeEqualTo
            TypedSettings(name = " ", radius = "300", refused = setOf(SettingField.NAME))
    }

    @Test
    fun `GIVEN settings typed WHEN they are closed THEN what was typed is dropped`() {
        type(radius = "300")

        viewModel.settings.onToggle()
        val result = viewModel.settings.typed

        result shouldBeEqualTo null
        draft.state.value shouldBeEqualTo MissionUiState()
    }

    @Test
    fun `GIVEN an altitude typed WHEN the settings open THEN its item closes and the text goes with it`() {
        viewModel.onItemSelected(item = 0)
        viewModel.onItemTyping(item = 0, ItemField.ALTITUDE, "15")

        viewModel.settings.onToggle()
        val result = draft.state.value.selected

        result shouldBeEqualTo null
        viewModel.typed shouldBeEqualTo TypedItem()
        viewModel.settings.typed shouldBeEqualTo TypedSettings()
    }

    @Test
    fun `GIVEN a radius typed WHEN an item is selected THEN the settings close and the text goes with them`() {
        type(radius = "300")

        viewModel.onItemSelected(item = 0)
        val result = viewModel.settings.typed

        result shouldBeEqualTo null
        draft.state.value shouldBeEqualTo MissionUiState(selected = 0)
    }

    @Test
    fun `GIVEN closed settings WHEN a late key arrives THEN nothing waits`() {
        viewModel.settings.onTyping(SettingField.RADIUS, "300")

        val result = viewModel.settings.typed

        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN a named route WHEN saved right after an altitude is applied THEN the new altitude is saved`() {
        val expected = MissionUiState().route.let {
            it.copy(items = listOf(RouteItem.TakeOff(15.0)) + it.items.drop(1))
        }
        coEvery { routes.save(NAME, expected) } returns SaveResult.Saved(ID)
        applyName()
        viewModel.onItemSelected(item = 0)
        viewModel.onItemTyping(item = 0, ItemField.ALTITUDE, "15")

        viewModel.onApplyTyped(item = 0)
        viewModel.settings.onSave()

        coVerifyOnce {
            routes.save(NAME, expected)
        }
    }

    @Test
    fun `GIVEN a route without a name WHEN saving THEN nothing is written and the name is asked for`() {
        viewModel.onItemSelected(item = 0)

        viewModel.settings.onSave()
        val result = viewModel.settings.typed

        result shouldBeEqualTo TypedSettings(refused = setOf(SettingField.NAME))
        draft.state.value.selected shouldBeEqualTo null
        coVerifyNever {
            routes.save(any(), any())
        }
    }

    @Test
    fun `GIVEN an altitude typed and not applied WHEN saving THEN nothing is written`() {
        applyName()
        viewModel.onItemSelected(item = 0)
        viewModel.onItemTyping(item = 0, ItemField.ALTITUDE, "15")

        viewModel.settings.onSave()

        coVerifyNever {
            routes.save(any(), any())
        }
    }

    @Test
    fun `GIVEN a radius typed and not applied WHEN saving THEN nothing is written`() {
        applyName()
        type(radius = "300")

        viewModel.settings.onSave()

        coVerifyNever {
            routes.save(any(), any())
        }
    }

    @Test
    fun `GIVEN a route being edited WHEN the editor closes and opens again THEN it is there, selection included`() {
        applyName()
        viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
        val left = draft.state.value

        val result = MissionViewModel(draft, telemetry).state.value

        result shouldBeEqualTo left
    }

    @Test
    fun `GIVEN a refused altitude WHEN the editor closes and opens again THEN nothing is refused`() {
        viewModel.onItemSelected(item = 0)
        viewModel.onItemTyping(item = 0, ItemField.ALTITUDE, "200")
        viewModel.onApplyTyped(item = 0)

        val result = MissionViewModel(draft, telemetry).state.value

        result.refused shouldBeEqualTo emptySet()
    }

    @Test
    fun `GIVEN a new route WHEN nothing was touched THEN it has nothing unsaved, and a name alone has`() {
        val untouched = MissionUiState()

        val result = listOf(untouched, untouched.copy(name = NAME)).map { it.unsaved }

        result shouldBeEqualTo listOf(false, true)
    }

    private fun type(name: String? = null, radius: String? = null) {
        viewModel.settings.onToggle()
        name?.let { viewModel.settings.onTyping(SettingField.NAME, it) }
        radius?.let { viewModel.settings.onTyping(SettingField.RADIUS, it) }
    }

    private fun applyName() {
        type(name = "North field")
        viewModel.settings.onApply()
    }

    private companion object {
        val ID = RouteId(7)
        val NAME = checkNotNull(RouteName.of("North field"))
    }
}
