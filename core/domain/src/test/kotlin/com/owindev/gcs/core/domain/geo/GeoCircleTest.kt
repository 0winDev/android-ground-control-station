package com.owindev.gcs.core.domain.geo

import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeLessOrEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-055")
@Tag("REQ-061")
class GeoCircleTest {

    @ParameterizedTest
    @CsvSource(
        "-35.3632621, 149.1652374, 0, -35.358755452, 149.165237400",
        "-35.3632621, 149.1652374, 45, -35.360075356, 149.169127455",
        "-35.3632621, 149.1652374, 90, -35.363261975, 149.170738985",
        "-35.3632621, 149.1652374, 180, -35.367768745, 149.165237400",
        "-35.3632621, 149.1652374, 270, -35.363261975, 149.159735815",
        "70.0, 25.0, 0, 70.004481811, 25.000000000",
        "70.0, 25.0, 45, 70.003168878, 25.009259992",
        "70.0, 25.0, 90, 69.999999519, 25.013093618",
        "70.0, 25.0, 270, 69.999999519, 24.986906382",
        "10.0, 179.9999, 90, 9.999999969, -179.995539594",
        "10.0, 179.9999, 45, 10.003196445, -179.996875275",
    )
    fun `GIVEN a home WHEN drawing the 500 m circle THEN each bearing's point is GeographicLib's within 10 cm`(
        homeLatitude: Double,
        homeLongitude: Double,
        bearing: Int,
        expectedLatitude: Double,
        expectedLongitude: Double,
    ) {
        val circle = GeoCircle.around(homeLatitude, homeLongitude, RADIUS)

        val result = circle[bearing * GeoCircle.POINTS / FULL_TURN_DEGREES].let {
            LocalPlane.distance(it.latitude, it.longitude, expectedLatitude, expectedLongitude)
        }

        result shouldBeLessOrEqualTo GEODESIC_TOLERANCE
    }

    @ParameterizedTest
    @CsvSource("-35.3632621, 149.1652374", "45.0, 7.0", "70.0, 25.0", "0.0, 10.0", "10.0, 179.9999")
    fun `GIVEN a home WHEN drawing the 500 m circle THEN every point is 500 m away as the geofence is judged`(
        homeLatitude: Double,
        homeLongitude: Double,
    ) {
        val circle = GeoCircle.around(homeLatitude, homeLongitude, RADIUS)

        val result = circle.maxOf {
            kotlin.math.abs(LocalPlane.distance(homeLatitude, homeLongitude, it.latitude, it.longitude) - RADIUS)
        }

        result shouldBeLessOrEqualTo PLANE_TOLERANCE
    }

    @Test
    fun `GIVEN a home WHEN drawing the circle THEN it is a closed ring of 128 sides from north`() {
        val home = GeoPoint(latitude = 45.0, longitude = 7.0)

        val result = GeoCircle.around(home.latitude, home.longitude, RADIUS)

        result.size shouldBeEqualTo 129
        result.first() shouldBeEqualTo result.last()
        result.first().longitude shouldBeEqualTo home.longitude
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY])
    fun `GIVEN a radius not positive or not finite WHEN drawing the circle THEN there is none`(radius: Double) {
        val result = GeoCircle.around(45.0, 7.0, radius)

        result shouldBeEqualTo emptyList()
    }

    @ParameterizedTest
    @ValueSource(doubles = [90.0, -90.0, Double.NaN])
    fun `GIVEN a home at a pole or not finite WHEN drawing the circle THEN there is none`(latitude: Double) {
        val result = GeoCircle.around(latitude, 7.0, RADIUS)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN an infinite longitude WHEN drawing the circle THEN there is none`() {
        val result = GeoCircle.around(45.0, Double.POSITIVE_INFINITY, RADIUS)

        result shouldBeEqualTo emptyList()
    }

    private companion object {
        const val RADIUS = 500.0
        const val FULL_TURN_DEGREES = 360
        const val GEODESIC_TOLERANCE = 0.1
        const val PLANE_TOLERANCE = 0.03
    }
}
