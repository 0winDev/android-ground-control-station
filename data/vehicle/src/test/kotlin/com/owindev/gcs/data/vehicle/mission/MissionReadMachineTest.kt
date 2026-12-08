package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemReached
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestList
import com.owindev.gcs.data.vehicle.mission.MissionReadMachine.State
import com.owindev.gcs.data.vehicle.mission.MissionReadMachine.Step
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/** One test per arrow of ADR 0010's download diagram, on vehicle 7. */
@Tag("REQ-058")
class MissionReadMachineTest {

    private lateinit var machine: MissionReadMachine

    @BeforeEach
    fun setUp() {
        machine = MissionReadMachine(SystemId(7))
    }

    @Test
    fun `GIVEN a vehicle WHEN started THEN its mission's count is asked for with 1,5 s`() {
        val result = machine.start()

        result shouldBeEqualTo Step(State.AskingCount(attempt = 1), LIST, 1.5.seconds)
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2])
    fun `GIVEN a count unanswered before the third time WHEN its wait passes THEN is asked for again`(attempt: Int) {
        val state = State.AskingCount(attempt, MissionResult.DENIED)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(State.AskingCount(attempt + 1, MissionResult.DENIED), LIST, 1.5.seconds)
    }

    @Test
    fun `GIVEN the third count unanswered WHEN its wait passes THEN failed without answer`() {
        val state = State.AskingCount(attempt = 3)

        val result = machine.onSilence(state)

        result shouldBeEqualTo failed(ReadFailure.NoAnswer)
    }

    @Test
    fun `GIVEN an error noted WHEN the third count's wait passes THEN failed as refused`() {
        val state = State.AskingCount(attempt = 3, MissionResult.DENIED)

        val result = machine.onSilence(state)

        result shouldBeEqualTo failed(ReadFailure.Refused(MissionResult.DENIED))
    }

    @Test
    fun `GIVEN a count asked for WHEN an error comes THEN it is noted and the wait runs on`() {
        val state = State.AskingCount(attempt = 2)

        val result = machine.on(state, ack(DENIED))

        result shouldBeEqualTo Step(State.AskingCount(attempt = 2, MissionResult.DENIED))
    }

    @Test
    fun `GIVEN an error noted WHEN another comes THEN the first is kept`() {
        val state = State.AskingCount(attempt = 2, MissionResult.DENIED)

        val result = machine.on(state, ack(ERROR))

        result.shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1])
    fun `GIVEN a count asked for WHEN it is 0 or home only THEN the mission is empty and acknowledged`(count: Int) {
        val state = State.AskingCount(attempt = 1, MissionResult.DENIED)

        val result = machine.on(state, count(count))

        result shouldBeEqualTo complete(VehicleMission.Items(emptyList()))
    }

    @ParameterizedTest
    @ValueSource(ints = [2, 161])
    fun `GIVEN a count asked for WHEN it is 2 to 161 THEN item 1 is asked for, never home`(count: Int) {
        val state = State.AskingCount(attempt = 2, MissionResult.DENIED)

        val result = machine.on(state, count(count))

        result shouldBeEqualTo Step(State.AskingItem(count, emptyList(), attempt = 1), request(seq = 1), 1.5.seconds)
    }

    @ParameterizedTest
    @ValueSource(ints = [162, 65_535])
    fun `GIVEN a count asked for WHEN it is above 161 THEN the mission is too long and acknowledged`(count: Int) {
        val state = State.AskingCount(attempt = 1)

        val result = machine.on(state, count(count))

        result shouldBeEqualTo complete(VehicleMission.TooLong(count - 1))
    }

    @Test
    fun `GIVEN item 1 asked for WHEN it comes THEN item 2 is asked for, a first time`() {
        val state = State.AskingItem(count = 3, emptyList(), attempt = 3)

        val result = machine.on(state, rtl(seq = 1))

        result shouldBeEqualTo Step(State.AskingItem(count = 3, listOf(RTL), 1), request(seq = 2), 1.5.seconds)
    }

    @Test
    fun `GIVEN the last item asked for WHEN it comes THEN the mission is complete in order and acknowledged`() {
        val state = State.AskingItem(count = 3, listOf(VehicleItem.Other), attempt = 1)

        val result = machine.on(state, rtl(seq = 2))

        result shouldBeEqualTo complete(VehicleMission.Items(listOf(VehicleItem.Other, RTL)))
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2])
    fun `GIVEN an item unanswered before the third time WHEN its wait passes THEN is asked for again`(attempt: Int) {
        val state = State.AskingItem(count = 3, listOf(RTL), attempt)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(state.copy(attempt = attempt + 1), request(seq = 2), 1.5.seconds)
    }

    @Test
    fun `GIVEN an item asked for a third time WHEN its wait passes THEN failed without answer`() {
        val state = State.AskingItem(count = 3, listOf(RTL), attempt = 3)

        val result = machine.onSilence(state)

        result shouldBeEqualTo failed(ReadFailure.NoAnswer)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 2, 4])
    fun `GIVEN an item asked for WHEN another count comes THEN failed, the mission changed`(count: Int) {
        val state = State.AskingItem(count = 3, listOf(RTL), attempt = 1)

        val result = machine.on(state, count(count))

        result shouldBeEqualTo failed(ReadFailure.Changed)
    }

    @Test
    fun `GIVEN an item asked for WHEN an error comes THEN failed as refused`() {
        val state = State.AskingItem(count = 3, listOf(RTL), attempt = 1)

        val result = machine.on(state, ack(DENIED))

        result shouldBeEqualTo failed(ReadFailure.Refused(MissionResult.DENIED))
    }

    @ParameterizedTest
    @MethodSource("ignoredWhileAskingCount")
    fun `GIVEN a count asked for WHEN a message matching no arrow comes THEN is ignored`(message: MavlinkMessage) {
        val state = State.AskingCount(attempt = 1)

        val result = machine.on(state, message)

        result.shouldBeNull()
    }

    @ParameterizedTest
    @MethodSource("ignoredWhileAskingItem")
    fun `GIVEN item 2 asked for WHEN a message matching no arrow comes THEN is ignored`(message: MavlinkMessage) {
        val state = State.AskingItem(count = 4, listOf(RTL), attempt = 1)

        val result = machine.on(state, message)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a download ended WHEN a count comes THEN is ignored`() {
        val state = failed(ReadFailure.NoAnswer).state

        val result = machine.on(state, count(3))

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a download WHEN its limit passes THEN failed without answer`() {
        val result = machine.onReadLimit()

        result shouldBeEqualTo failed(ReadFailure.NoAnswer)
    }

    @Test
    fun `GIVEN a request WHEN the sender refuses it THEN failed as not sent`() {
        val result = machine.onSendRefused(NotSentReason.LinkLost)

        result shouldBeEqualTo failed(ReadFailure.NotSent(NotSentReason.LinkLost))
    }

    @Test
    fun `GIVEN 160 items and home WHEN reading the limit THEN is 484,5 s`() {
        val result = readLimit(count = 161)

        result shouldBeEqualTo 484.5.seconds
    }

    private companion object {
        const val ACCEPTED = 0
        const val ERROR = 1
        const val DENIED = 14
        const val FENCE = 1

        val LIST = MissionRequestList(targetSystem = 7, targetComponent = 1, missionType = 0)
        val RTL = VehicleItem.Known(RouteItem.ReturnToLaunch)

        @JvmStatic
        fun ignoredWhileAskingCount(): List<MavlinkMessage> = listOf(
            count(3).copy(missionType = FENCE),
            ack(DENIED).copy(missionType = FENCE),
            ack(ACCEPTED),
            rtl(seq = 1),
            MissionRequest(255, 190, seq = 1, missionType = 0),
            MissionItemReached(seq = 1),
        )

        @JvmStatic
        fun ignoredWhileAskingItem(): List<MavlinkMessage> = listOf(
            count(4),
            count(5).copy(missionType = FENCE),
            ack(DENIED).copy(missionType = FENCE),
            ack(ACCEPTED),
            rtl(seq = 1),
            rtl(seq = 3),
            rtl(seq = 2).copy(missionType = FENCE),
            MissionRequest(255, 190, seq = 2, missionType = 0),
            MissionItemReached(seq = 2),
        )

        fun request(seq: Int) = MissionRequestInt(targetSystem = 7, targetComponent = 1, seq, missionType = 0)

        fun count(count: Int) = MissionCount(255, 190, count, missionType = 0, opaqueId = 0)

        fun ack(type: Int) = MissionAck(255, 190, type, missionType = 0, opaqueId = 0)

        fun complete(mission: VehicleMission) = Step(
            State.Ended(DownloadResult.Complete(mission)),
            MissionAck(targetSystem = 7, targetComponent = 1, type = ACCEPTED, missionType = 0, opaqueId = 0),
        )

        fun failed(failure: ReadFailure) = Step(State.Ended(DownloadResult.Failed(failure)))

        fun rtl(seq: Int) = MissionItemInt(
            targetSystem = 255,
            targetComponent = 190,
            seq = seq,
            frame = 0,
            command = 20,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            x = 0,
            y = 0,
            z = 0f,
            missionType = 0,
        )
    }
}
