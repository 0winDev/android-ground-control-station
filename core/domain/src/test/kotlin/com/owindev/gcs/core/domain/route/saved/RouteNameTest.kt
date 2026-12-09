package com.owindev.gcs.core.domain.route.saved

import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-059")
class RouteNameTest {

    @Test
    fun `GIVEN a name with spaces around it WHEN making a route name THEN it keeps the trimmed text`() {
        val text = "  Field north "

        val result = RouteName.of(text)?.text

        result shouldBeEqualTo "Field north"
    }

    @Test
    fun `GIVEN a name of only spaces WHEN making a route name THEN there is none`() {
        val text = "   "

        val result = RouteName.of(text)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an empty name WHEN making a route name THEN there is none`() {
        val text = ""

        val result = RouteName.of(text)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a name of 64 characters WHEN making a route name THEN it is kept whole`() {
        val text = "a".repeat(64)

        val result = RouteName.of(text)?.text

        result shouldBeEqualTo text
    }

    @Test
    fun `GIVEN a name of 65 characters WHEN making a route name THEN there is none`() {
        val text = "a".repeat(65)

        val result = RouteName.of(text)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a name of 64 characters with spaces around it WHEN making a route name THEN it is kept`() {
        val name = "a".repeat(64)
        val text = " $name "

        val result = RouteName.of(text)?.text

        result shouldBeEqualTo name
    }
}
