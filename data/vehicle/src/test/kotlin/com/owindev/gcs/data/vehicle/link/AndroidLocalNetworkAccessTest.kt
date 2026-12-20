package com.owindev.gcs.data.vehicle.link

import java.net.SocketException
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-005")
class AndroidLocalNetworkAccessTest {

    private val eperm = SocketException("sendto failed: EPERM (Operation not permitted)")

    @Test
    fun `GIVEN Android 17 without the permission WHEN an EPERM ends the link THEN it is a denial`() {
        val access = localNetworkAccess(permitted = { false }, isPermissionError = { it === eperm })

        val result = access.denies(eperm)

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN Android 17 with the permission WHEN an EPERM ends the link THEN it stays a failure`() {
        val access = localNetworkAccess(permitted = { true }, isPermissionError = { it === eperm })

        val result = access.denies(eperm)

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN Android 16 without the permission WHEN an EPERM ends the link THEN it stays a failure`() {
        val access = localNetworkAccess(
            sdkInt = ANDROID_16_SDK,
            permitted = { false },
            isPermissionError = { it === eperm },
        )

        val result = access.denies(eperm)

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN Android 17 without the permission WHEN another error ends the link THEN it stays a failure`() {
        val access = localNetworkAccess(permitted = { false }, isPermissionError = { it === eperm })

        val result = access.denies(SocketException("Network is unreachable"))

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN Android 16 without the permission WHEN read THEN the local network is granted`() {
        val access = localNetworkAccess(sdkInt = ANDROID_16_SDK, permitted = { false })

        val result = access.granted.value

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN Android 17 without the permission WHEN read THEN the local network is not granted`() {
        val access = localNetworkAccess(permitted = { false })

        val result = access.granted.value

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN Android 17 without the permission WHEN it is allowed and read again THEN it is granted`() {
        var permitted = false
        val access = localNetworkAccess(permitted = { permitted })

        permitted = true
        access.refresh()
        val result = access.granted.value

        result shouldBeEqualTo true
    }
}

private const val ANDROID_16_SDK = 36
