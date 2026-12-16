package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.testing.verifyOnce
import com.owindev.gcs.data.vehicle.file.temporary
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimedValue
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-064")
class SigningClockTest {

    @TempDir
    lateinit var temp: File

    private val stored get() = File(temp, SigningClock.FILE_NAME)

    private val device: Clock = mockk()

    private val logged = mutableListOf<String>()

    private lateinit var clock: SigningClock

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } answers {
            logged += secondArg<String>()
            0
        }
        every { device.millis() } returns DEVICE_MILLIS
        clock = clockIn(temp)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN a first start WHEN asking for a time THEN it is the device's, in 10 us since 2015`() = runTest {
        val signing = clock

        val result = signing.spend()

        result shouldBeEqualTo DEVICE_TIME
    }

    @Test
    fun `GIVEN the device's clock stopped WHEN asking again THEN each time is one more`() = runTest {
        clock.spend()

        val result = List(3) { clock.spend() }

        result shouldBeEqualTo listOf(DEVICE_TIME + 1, DEVICE_TIME + 2, DEVICE_TIME + 3)
    }

    @Test
    fun `GIVEN the device's clock put back an hour WHEN asking again THEN the time still goes up`() = runTest {
        clock.spend()
        every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS

        val result = clock.spend()

        result shouldBeEqualTo DEVICE_TIME + 1
    }

    @Test
    fun `GIVEN a vehicle ahead WHEN asking for a time THEN it is the vehicle's, and goes up from there`() = runTest {
        clock.heard(VEHICLE_AHEAD)
        clock.heard(DEVICE_TIME)

        val result = List(2) { clock.spend() }

        result shouldBeEqualTo listOf(VEHICLE_AHEAD, VEHICLE_AHEAD + 1)
    }

    @Test
    fun `GIVEN times used within half a minute WHEN restarting with the clock an hour back THEN none is used again`() =
        runTest {
            val used = listOf(0L, 10_000L, 29_999L).map { elapsed ->
                every { device.millis() } returns DEVICE_MILLIS + elapsed
                clock.spend()!!
            }
            every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS

            val result = clockIn(temp).spend()

            used.last() shouldBeEqualTo DEVICE_TIME + 2_999_900
            result shouldBeEqualTo DEVICE_TIME + 6_000_000
        }

    @Test
    fun `GIVEN a time a minute after the one stored WHEN restarting with the clock back THEN it starts after it`() =
        runTest {
            clock.spend()
            every { device.millis() } returns DEVICE_MILLIS + 60_000
            clock.spend()
            every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS

            val result = clockIn(temp).spend()

            result shouldBeEqualTo DEVICE_TIME + 12_000_000
        }

    @Test
    fun `GIVEN a vehicle an hour ahead WHEN restarting without hearing it THEN it starts after the last one used`() =
        runTest {
            clock.spend()
            clock.heard(VEHICLE_AHEAD)
            clock.spend()

            val result = clockIn(temp).spend()

            result shouldBeEqualTo VEHICLE_AHEAD + 6_000_000
        }

    @Test
    fun `GIVEN a restart and the clock back WHEN judging a received frame THEN it is by the time before the restart`() =
        runTest {
            clock.spend()
            every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS

            val result = clockIn(temp).now()

            result shouldBeEqualTo DEVICE_TIME + 5_999_999
        }

    @Test
    fun `GIVEN a time only looked at WHEN asking for one THEN none was spent`() = runTest {
        val before = clock.now()

        val result = clock.spend()

        before shouldBeEqualTo DEVICE_TIME
        result shouldBeEqualTo DEVICE_TIME
    }

    @Test
    fun `GIVEN a vehicle ahead WHEN judging a received frame THEN it is by the vehicle's time`() = runTest {
        clock.heard(VEHICLE_AHEAD)

        val result = clock.now()

        result shouldBeEqualTo VEHICLE_AHEAD
    }

    @Test
    fun `GIVEN a disk that refuses it WHEN asking for times THEN they are given and it is logged once`() = runTest {
        stored.temporary.mkdir()

        val result = List(3) { clock.spend() }

        result shouldBeEqualTo listOf(DEVICE_TIME, DEVICE_TIME + 1, DEVICE_TIME + 2)
        verifyOnce {
            Log.w(any(), any<String>())
        }
    }

    @Test
    fun `GIVEN half a minute since the last one stored WHEN asking for a time THEN it is stored ahead`() = runTest {
        clock.spend()
        every { device.millis() } returns DEVICE_MILLIS + 30_000
        clock.spend()
        every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS

        val result = clockIn(temp).spend()

        result shouldBeEqualTo DEVICE_TIME + 3_000_000 + 6_000_000
    }

    @Test
    fun `GIVEN a disk that hangs WHEN asking for times THEN only the first waits, for 250 ms`() = runTest {
        val hung = clockIn(temp, scope = CoroutineScope(StandardTestDispatcher(TestCoroutineScheduler())))
        val waits = List(3) { testTimeSource.measureTimedValue { hung.spend() } }

        val result = waits.map { it.duration }

        waits.map { it.value } shouldBeEqualTo listOf(DEVICE_TIME, DEVICE_TIME + 1, DEVICE_TIME + 2)
        result shouldBeEqualTo listOf(250.milliseconds, Duration.ZERO, Duration.ZERO)
        logged shouldBeEqualTo listOf("The signing time is still being stored")
    }

    @Test
    fun `GIVEN a disk that hangs half a minute ahead WHEN asking for a time THEN it does not wait`() = runTest {
        val disk = StandardTestDispatcher(TestCoroutineScheduler())
        val hanging = clockIn(temp, CoroutineScope(disk))
        launch { hanging.spend() }
        runCurrent()
        disk.scheduler.runCurrent()
        advanceUntilIdle()
        every { device.millis() } returns DEVICE_MILLIS + 30_000

        val result = testTimeSource.measureTimedValue { hanging.spend() }

        result shouldBeEqualTo TimedValue(DEVICE_TIME + 3_000_000, Duration.ZERO)
    }

    @Test
    fun `GIVEN a disk that works again WHEN asking for the next time THEN it is stored at once`() = runTest {
        stored.temporary.mkdir()
        clock.spend()
        stored.temporary.delete()
        clock.spend()
        every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS

        val result = clockIn(temp).spend()

        result shouldBeEqualTo DEVICE_TIME + 1 + 6_000_000
    }

    @Test
    fun `GIVEN a file cut, too long, or with no possible time WHEN starting THEN the device's clock is used`() =
        runTest {
            val contents = listOf(ByteArray(0), ByteArray(7) { 1 }, ByteArray(9), ByteArray(8) { -1 }, HUGE)

            val result = contents.map { content ->
                stored.writeBytes(content)
                clockIn(temp).spend()
            }

            result shouldBeEqualTo List(contents.size) { DEVICE_TIME }
            logged shouldBeEqualTo listOf(0, 7, 9, 8, 8).map { "The stored signing time is not one: $it bytes" }
        }

    @Test
    fun `GIVEN a file that cannot be read WHEN starting THEN the device's clock is used`() = runTest {
        stored.mkdir()

        val result = clock.spend()

        result shouldBeEqualTo DEVICE_TIME
    }

    @Test
    fun `GIVEN a device set before 2015 or past 48 bits WHEN asking for a time THEN its clock counts for nothing`() =
        runTest {
            val devices = listOf(0L, LAST_POSSIBLE_MILLIS + 1)

            val result = devices.mapIndexed { index, millis ->
                every { device.millis() } returns millis
                clockIn(File(temp, "$index")).spend()
            }

            result shouldBeEqualTo listOf(6_000_000L, 6_000_000L)
        }

    @Test
    fun `GIVEN the last time 48 bits can hold WHEN asking for two THEN only the first is given`() = runTest {
        clock.heard(0xFFFF_FFFF_FFFF)

        val result = List(2) { clock.spend() }

        result shouldBeEqualTo listOf(0xFFFF_FFFF_FFFF, null)
    }

    @Test
    fun `GIVEN the last time 48 bits can hold stored WHEN restarting twice THEN neither start gives another`() =
        runTest {
            clock.heard(0xFFFF_FFFF_FFFF)
            clock.spend()

            val result = List(2) { clockIn(temp).spend() }

            result shouldBeEqualTo listOf(null, null)
        }

    @Test
    fun `GIVEN a restart with the clock back and a disk that hangs WHEN asking for a time THEN it waits 250 ms`() =
        runTest {
            clock.spend()
            every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS
            val hung = clockIn(temp, scope = CoroutineScope(StandardTestDispatcher(TestCoroutineScheduler())))

            val result = testTimeSource.measureTimedValue { hung.spend() }

            result shouldBeEqualTo TimedValue(DEVICE_TIME + 6_000_000, 250.milliseconds)
        }

    @Test
    fun `GIVEN a disk that fails, works and fails again WHEN asking for times THEN each failure is logged`() = runTest {
        stored.temporary.mkdir()
        clock.spend()
        stored.temporary.delete()
        clock.spend()
        stored.temporary.mkdir()
        every { device.millis() } returns DEVICE_MILLIS + 60_000

        clock.spend()

        logged.size shouldBeEqualTo 2
    }

    @Test
    fun `GIVEN a time read at the start WHEN the file changes later THEN the one read counts`() = runTest {
        clock.spend()
        every { device.millis() } returns DEVICE_MILLIS - HOUR_MILLIS
        val restarted = clockIn(temp)
        restarted.load()
        stored.delete()

        val result = restarted.spend()

        result shouldBeEqualTo DEVICE_TIME + 6_000_000
    }

    private fun clockIn(directory: File, scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)) =
        SigningClock(directory, device, scope)

    private suspend fun SigningClock.spend(): Long? {
        prepare()
        return next()
    }

    private companion object {
        // 2026-12-16T12:00:00Z; Python: (datetime - datetime(2015, 1, 1)) / timedelta(microseconds=10).
        const val DEVICE_MILLIS = 1_797_422_400_000L
        const val DEVICE_TIME = 37_735_200_000_000L
        const val HOUR_MILLIS = 3_600_000L
        const val VEHICLE_AHEAD = DEVICE_TIME + 360_000_000L

        // 2^48 - 1 in units of 10 us after 2015, rounded down to a millisecond.
        const val LAST_POSSIBLE_MILLIS = 1_420_070_400_000L + 2_814_749_767_106L
        val HUGE = byteArrayOf(0, 1, 0, 0, 0, 0, 0, 0)
    }
}
