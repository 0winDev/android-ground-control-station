package com.owindev.gcs.feature.mission

import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.platform.app.InstrumentationRegistry
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadResult
import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Test

/** Whole sentences in each language, texts inside texts included (REQ-057). */
class WordsTest {

    @Test
    fun `GIVEN_a_route_not_valid_WHEN_read_in_each_language_THEN_its_violation_is_inside_the_sentence`() {
        val violations = listOf(RouteViolation.OutsideGeofence(1, 567.4), RouteViolation.HoldOutOfRange(1))
        val notSent = UploadResult.NotSent(UploadNotSentReason.NotValid(RouteVerdict.Invalid(violations)))

        val result = listOf(Locale.ENGLISH, SPANISH).map { notSent.read(it) }

        result shouldBeEqualTo listOf(
            listOf(
                "Not uploaded: the route is not valid. Waypoint 1 outside the geofence: 567 m > 500 m, and 1 more",
                "This upload changed nothing on the vehicle: only reading its mission says what it holds",
            ),
            listOf(
                "Ruta no subida: la ruta no es válida. Waypoint 1 fuera de la geovalla: 567 m > 500 m, y 1 más",
                "Esta subida no cambió nada en el vehículo: lo que tiene solo se sabe leyendo su misión",
            ),
        )
    }

    @Test
    fun `GIVEN_a_partial_mission_not_cleared_WHEN_read_in_each_language_THEN_it_says_what_may_be_on_board`() {
        val rejected = UploadResult.Rejected(
            MissionResult.INVALID_PARAM7,
            OnBoardMission.Partial(routeItems = 3..3, count = 4),
            MissionClear.Refused(MissionResult.ERROR),
        )

        val result = listOf(Locale.ENGLISH, SPANISH).map { rejected.read(it) }

        result shouldBeEqualTo listOf(
            listOf(
                "The vehicle refused the route: an altitude is not valid",
                "The vehicle may hold a partial mission: the route's first 2 of 3 items, take off included, " +
                    "then what is left of the previous one",
                "It refused to clear it (generic error, or it takes no mission commands now): that mission, or none, may be on board",
                "Do not fly it in AUTO: upload the route again first",
            ),
            listOf(
                "El vehículo rechazó la ruta: una altitud no es válida",
                "El vehículo puede tener una misión parcial: los primeros 2 de los 3 ítems de la ruta, " +
                    "con el despegue, y después lo que quede de la anterior",
                "Rechazó borrarla (error genérico, o ahora no acepta órdenes de misión): puede tener a bordo esa misión o ninguna",
                "No la vueles en AUTO: vuelve a subir antes la ruta",
            ),
        )
    }

    private fun UploadResult.read(locale: Locale): List<String> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        val resources: Resources = context.createConfigurationContext(configuration).resources
        return words(ROUTE, locale).map { it.text(resources) }
    }

    private companion object {
        val SPANISH: Locale = Locale.forLanguageTag("es")
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
