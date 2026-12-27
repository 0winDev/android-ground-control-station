package com.owindev.gcs.core.domain.cot

import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-071")
class CotDestinationTest {

    private lateinit var destinations: CotDestination.Companion

    @BeforeEach
    fun setUp() {
        destinations = CotDestination
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.0.0.0", "10.0.2.2", "127.0.0.1", "192.168.1.255", "223.255.255.255"])
    fun `GIVEN an address that may be unicast WHEN setting it THEN is taken as written`(address: String) {
        val result = destinations.of(address, port = 4242)

        result?.address shouldBeEqualTo address
        result?.port shouldBeEqualTo 4242
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "0.0.0.0", "0.1.2.3", "224.0.0.1", "239.2.3.1", "239.255.255.255", "240.0.0.1", "254.1.1.1",
            "255.255.255.255",
        ],
    )
    fun `GIVEN an address that is not unicast WHEN setting it THEN is refused`(address: String) {
        val result = destinations.of(address, port = 4242)

        result.shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", " ", "atak.local", "localhost", "10.0.2", "10.0.2.2.2", "10.0.2.256", "10.0.256.2", "10.0.2.02",
            "010.0.2.2", "10.0.2.-1", "10.0.2.2 ", "10.0.2.2:4242", "::1", "167772674", "0x0a.0.2.2",
            "\u0661\u0660.0.2.2",
        ],
    )
    fun `GIVEN what is not an IPv4 address in digits WHEN setting it THEN is refused`(address: String) {
        val result = destinations.of(address, port = 4242)

        result.shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 65_535])
    fun `GIVEN a port at the edge of its range WHEN setting it THEN is taken`(port: Int) {
        val result = destinations.of(ADDRESS, port)

        result?.port shouldBeEqualTo port
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 65_536])
    fun `GIVEN a port out of range WHEN setting it THEN is refused`(port: Int) {
        val result = destinations.of(ADDRESS, port)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN settings with a destination and a callsign WHEN printing them THEN neither shows`() {
        val settings = CotSettings(
            enabled = true,
            destination = destinations.of(ADDRESS, port = 4242),
            callsign = checkNotNull(CotCallsign.of("HALCON")),
        )

        val result = settings.toString()

        listOf(ADDRESS, "4242", "HALCON").filter { it in result } shouldBeEqualTo emptyList()
    }

    private companion object {
        const val ADDRESS = "192.168.1.20"
    }
}
