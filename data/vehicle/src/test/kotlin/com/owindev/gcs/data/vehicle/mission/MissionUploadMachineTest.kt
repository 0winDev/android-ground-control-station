package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.upload.BadRequest
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionClearAll
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.data.vehicle.mission.MissionUploadMachine.State
import com.owindev.gcs.data.vehicle.mission.MissionUploadMachine.Step
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource

/** One test per arrow of ADR 0010's diagram, on a plan of home, a take off and an RTL. */
@Tag("REQ-056")
class MissionUploadMachineTest {

    private val items = listOf(home(), item(seq = 1), item(seq = 2))
    private val plan = requireNotNull(MissionUploadPlan.of(items))
    private val count = plan.countMessage()

    private lateinit var machine: MissionUploadMachine

    @BeforeEach
    fun setUp() {
        machine = MissionUploadMachine(plan)
    }

    @Test
    fun `GIVEN a plan WHEN started THEN the first count is sent and answered within 1,5 s`() {
        val result = machine.start()

        result shouldBeEqualTo Step(State.SendingCount(attempt = 1), count, 1.5.seconds)
    }

    @Test
    fun `GIVEN the first count unanswered WHEN its wait passes THEN the second is sent with 1,5 s`() {
        val state = State.SendingCount(attempt = 1)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(State.SendingCount(attempt = 2), count, 1.5.seconds)
    }

    @Test
    fun `GIVEN the second count unanswered WHEN its wait passes THEN the last is sent with 9 s`() {
        val state = State.SendingCount(attempt = 2)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(State.SendingCount(attempt = 3), count, 9.seconds)
    }

    @Test
    fun `GIVEN the last count unanswered WHEN its wait passes THEN no answer with the previous mission maybe cut`() {
        val state = State.SendingCount(attempt = 3)

        val result = machine.onSilence(state)

        result shouldBeEqualTo clearing(noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(count = 3)))
    }

    @Test
    fun `GIVEN a count sent WHEN MISSION_REQUEST asks for seq 0 THEN home's placeholder is sent with 9 s`() {
        val state = State.SendingCount(attempt = 2)

        val result = machine.on(state, request(seq = 0))

        result shouldBeEqualTo Step(State.Transferring(highest = 0, sent = true), items[0], 9.seconds)
    }

    @Test
    fun `GIVEN an item sent WHEN MISSION_REQUEST_INT asks for the next THEN that item is sent with 9 s`() {
        val state = State.Transferring(highest = 0, sent = true)

        val result = machine.on(state, requestInt(seq = 1))

        result shouldBeEqualTo Step(State.Transferring(highest = 1, sent = true), items[1], 9.seconds)
    }

    @Test
    fun `GIVEN item 1 sent WHEN seq 0 is asked for again THEN item 0 is sent again and 1 stays the highest`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, request(seq = 0))

        result shouldBeEqualTo Step(State.Transferring(highest = 1, sent = true, asked = 0), items[0], 9.seconds)
    }

    @Test
    fun `GIVEN item 1 sent WHEN seq 1 is asked for again THEN item 1 is sent again`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, request(seq = 1))

        result shouldBeEqualTo Step(State.Transferring(highest = 1, sent = true), items[1], 9.seconds)
    }

    @Test
    fun `GIVEN item 1 sent WHEN seq 3 of 3 is asked for THEN failed outwaited with a partial mission`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, request(seq = 3))

        result shouldBeEqualTo outwaiting(failed(BadRequest.OutOfRange(3), partial(1..2)))
    }

    @Test
    fun `GIVEN a count sent WHEN seq 3 of 3 is asked for THEN failed after the vehicle is outwaited`() {
        val state = State.SendingCount(attempt = 1)

        val result = machine.on(state, requestInt(seq = 3))

        result shouldBeEqualTo outwaiting(failed(BadRequest.OutOfRange(3), OnBoardMission.PreviousCut(3)))
    }

    @Test
    fun `GIVEN item 1 sent WHEN the fence's seq 2 is asked for THEN failed after the vehicle is outwaited`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, request(seq = 2, missionType = MAV_MISSION_TYPE_FENCE))

        result shouldBeEqualTo outwaiting(
            failed(BadRequest.OtherMissionType(MAV_MISSION_TYPE_FENCE), partial(1..2)),
        )
    }

    @Test
    fun `GIVEN the last item sent WHEN ACCEPTED comes THEN the upload is accepted`() {
        val state = State.Transferring(highest = 2, sent = true)

        val result = machine.on(state, ack(type = MAV_MISSION_ACCEPTED))

        result shouldBeEqualTo ended(UploadResult.Accepted)
    }

    @Test
    fun `GIVEN the last item asked for but not sent WHEN ACCEPTED comes THEN it is not this upload's`() {
        val state = State.Transferring(highest = 2, sent = false)

        val result = machine.on(state, ack(type = MAV_MISSION_ACCEPTED))

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an item before the last sent WHEN ACCEPTED comes THEN it is not this upload's`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, ack(type = MAV_MISSION_ACCEPTED))

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an item sent twice WHEN INVALID_SEQUENCE comes THEN it is ignored and the wait restarts at 9 s`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, ack(type = MAV_MISSION_INVALID_SEQUENCE))

        result shouldBeEqualTo Step(state, wait = 9.seconds)
    }

    @Test
    fun `GIVEN item 1 sent WHEN an error ACK comes THEN rejected with the items before it stored`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, ack(type = MAV_MISSION_INVALID_PARAM1))

        result shouldBeEqualTo clearing(rejected(MissionResult.INVALID_PARAM1, partial(1..1)))
    }

    @Test
    fun `GIVEN the first count sent WHEN NO_SPACE comes THEN rejected with the previous mission untouched`() {
        val state = State.SendingCount(attempt = 1)

        val result = machine.on(state, ack(type = MAV_MISSION_NO_SPACE))

        result shouldBeEqualTo ended(rejected(MissionResult.NO_SPACE, OnBoardMission.Previous))
    }

    @Test
    fun `GIVEN the last count sent WHEN OPERATION_CANCELLED comes THEN rejected with the previous mission cut`() {
        val state = State.SendingCount(attempt = 3)

        val result = machine.on(state, ack(type = MAV_MISSION_OPERATION_CANCELLED))

        result shouldBeEqualTo clearing(
            rejected(MissionResult.OPERATION_CANCELLED, OnBoardMission.PreviousCut(count = 3)),
        )
    }

    @Test
    fun `GIVEN a count sent WHEN ACCEPTED or INVALID_SEQUENCE comes THEN neither is this upload's`() {
        val state = State.SendingCount(attempt = 1)

        val result = listOf(MAV_MISSION_ACCEPTED, MAV_MISSION_INVALID_SEQUENCE).map { machine.on(state, ack(it)) }

        result shouldBeEqualTo listOf(null, null)
    }

    @Test
    fun `GIVEN an upload WHEN an ACK of the fence comes THEN it is ignored in every phase`() {
        val states = listOf(State.SendingCount(attempt = 1), State.Transferring(highest = 1, sent = true))

        val result = states.map { machine.on(it, ack(MAV_MISSION_NO_SPACE, missionType = MAV_MISSION_TYPE_FENCE)) }

        result shouldBeEqualTo listOf(null, null)
    }

    @Test
    fun `GIVEN an upload WHEN telemetry comes THEN it is no event and keeps the running wait`() {
        val states = listOf(State.SendingCount(attempt = 1), State.Transferring(highest = 1, sent = true))

        val result = states.flatMap { state -> TELEMETRY.map { machine.on(state, it) } }

        result shouldBeEqualTo listOf(null, null, null, null)
    }

    @Test
    fun `GIVEN item 1 sent WHEN 9 s pass in silence THEN no answer with item 1 maybe stored`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.onSilence(state)

        result shouldBeEqualTo clearing(noAnswer(stoppedBy = null, partial(1..2)))
    }

    @Test
    fun `GIVEN the last item sent WHEN 9 s pass in silence THEN no answer with the whole route maybe stored`() {
        val state = State.Transferring(highest = 2, sent = true)

        val result = machine.onSilence(state)

        result shouldBeEqualTo clearing(noAnswer(stoppedBy = null, partial(2..3)))
    }

    @Test
    fun `GIVEN the first count WHEN its send is refused THEN not sent`() {
        val state = State.SendingCount(attempt = 1)

        val result = machine.onSendRefused(state, NotSentReason.LinkLost)

        result shouldBeEqualTo ended(UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.LinkLost)))
    }

    @Test
    fun `GIVEN the second count WHEN its send is refused THEN the vehicle is outwaited 9 s`() {
        val state = State.SendingCount(attempt = 2)

        val result = machine.onSendRefused(state, NotSentReason.RouteChanged)

        result shouldBeEqualTo outwaiting(
            noAnswer(NotSentReason.RouteChanged, OnBoardMission.PreviousCut(count = 3)),
        )
    }

    @Test
    fun `GIVEN item 1 to send WHEN its send is refused THEN the vehicle is outwaited with item 1 not stored`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.onSendRefused(state, NotSentReason.KeyChanged)

        result shouldBeEqualTo outwaiting(noAnswer(NotSentReason.KeyChanged, partial(1..1)))
    }

    @Test
    fun `GIVEN a count sent WHEN the sender stops THEN the vehicle is outwaited 9 s`() {
        val state = State.SendingCount(attempt = 1)

        val result = machine.onStop(state, NotSentReason.Replay)

        result shouldBeEqualTo outwaiting(
            noAnswer(NotSentReason.Replay, OnBoardMission.PreviousCut(count = 3)),
        )
    }

    @Test
    fun `GIVEN item 1 sent WHEN the sender stops THEN the vehicle is outwaited with item 1 maybe stored`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.onStop(state, NotSentReason.LinkLost)

        result shouldBeEqualTo outwaiting(noAnswer(NotSentReason.LinkLost, partial(1..2)))
    }

    @Test
    fun `GIVEN an outwaited upload WHEN the vehicle asks or answers THEN nothing is sent nor ended`() {
        val state = State.Outwaiting(noAnswer(NotSentReason.LinkLost, partial(1..2)))

        val result = listOf(request(seq = 2), ack(MAV_MISSION_ACCEPTED)).map { machine.on(state, it) }

        result shouldBeEqualTo listOf(null, null)
    }

    @Test
    fun `GIVEN an outwaited upload WHEN a stop or a refusal comes THEN it keeps its result and wait`() {
        val state = State.Outwaiting(noAnswer(NotSentReason.LinkLost, partial(1..2)))

        val result = listOf(
            machine.onStop(state, NotSentReason.Replay),
            machine.onSendRefused(state, NotSentReason.Replay),
        )

        result shouldBeEqualTo listOf(Step(state), Step(state))
    }

    @Test
    fun `GIVEN an outwaited upload WHEN 9 s pass THEN its result comes with its mission cleared`() {
        val state = State.Outwaiting(noAnswer(NotSentReason.LinkLost, partial(1..2)))

        val result = machine.onSilence(state)

        result shouldBeEqualTo clearing(noAnswer(NotSentReason.LinkLost, partial(1..2)))
    }

    @Test
    fun `GIVEN item 1 sent WHEN OPERATION_CANCELLED comes THEN rejected with item 1 maybe stored`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.on(state, ack(type = MAV_MISSION_OPERATION_CANCELLED))

        result shouldBeEqualTo clearing(rejected(MissionResult.OPERATION_CANCELLED, partial(1..2)))
    }

    @Test
    fun `GIVEN the second count sent WHEN DENIED comes THEN rejected outwaited with the mission maybe cut`() {
        val state = State.SendingCount(attempt = 2)

        val result = machine.on(state, ack(type = MAV_MISSION_DENIED))

        result shouldBeEqualTo outwaiting(
            rejected(MissionResult.DENIED, OnBoardMission.PreviousCut(count = 3)),
        )
    }

    @Test
    fun `GIVEN item 2 sent and a repeat of item 1 WHEN that repeat is refused THEN item 2 stays maybe stored`() {
        val state = State.Transferring(highest = 2, sent = true, asked = 1)

        val result = machine.onSendRefused(state, NotSentReason.LinkLost)

        result shouldBeEqualTo outwaiting(noAnswer(NotSentReason.LinkLost, partial(2..3)))
    }

    @Test
    fun `GIVEN an ended upload WHEN anything happens THEN it stays ended`() {
        val state = State.Ended(UploadResult.Accepted)

        val result = listOf(
            machine.on(state, request(seq = 0)),
            machine.on(state, ack(MAV_MISSION_NO_SPACE)),
            machine.onSilence(state),
            machine.onSendRefused(state, NotSentReason.LinkLost),
            machine.onStop(state, NotSentReason.LinkLost),
        )

        result shouldBeEqualTo listOf(null, null, Step(state), Step(state), Step(state))
    }

    @Test
    fun `GIVEN a count sent WHEN the upload limit passes THEN no answer outwaited with the mission maybe cut`() {
        val state = State.SendingCount(attempt = 2)

        val result = machine.onUploadLimit(state)

        result shouldBeEqualTo
            outwaiting(noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(count = 3)))
    }

    @Test
    fun `GIVEN item 1 sent WHEN the upload limit passes THEN no answer outwaited with item 1 maybe stored`() {
        val state = State.Transferring(highest = 1, sent = true)

        val result = machine.onUploadLimit(state)

        result shouldBeEqualTo outwaiting(noAnswer(stoppedBy = null, partial(1..2)))
    }

    @Test
    fun `GIVEN an outwaited, clearing or ended upload WHEN the upload limit passes THEN nothing changes`() {
        val states = listOf(
            State.Outwaiting(UploadResult.Accepted),
            State.Clearing(attempt = 1, CUT),
            State.Ended(UploadResult.Accepted),
        )

        val result = states.map { machine.onUploadLimit(it) }

        result shouldBeEqualTo states.map { Step(it) }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failuresThatMayHaveChangedTheMission")
    fun `GIVEN an outwaited failure that may have changed the mission WHEN 9 s pass THEN only the mission is cleared`(
        failure: UploadResult,
    ) {
        val state = State.Outwaiting(failure)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(State.Clearing(attempt = 1, failure), CLEAR, 1.5.seconds)
    }

    @Test
    fun `GIVEN the first clear unanswered WHEN its wait passes THEN the second is sent with 1,5 s`() {
        val state = State.Clearing(attempt = 1, CUT)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(State.Clearing(attempt = 2, CUT), CLEAR, 1.5.seconds)
    }

    @Test
    fun `GIVEN the second clear unanswered WHEN its wait passes THEN the last is sent with 1,5 s`() {
        val state = State.Clearing(attempt = 2, CUT)

        val result = machine.onSilence(state)

        result shouldBeEqualTo Step(State.Clearing(attempt = 3, CUT), CLEAR, 1.5.seconds)
    }

    @Test
    fun `GIVEN the last clear unanswered WHEN its wait passes THEN no answer to it and the mission stays cut`() {
        val state = State.Clearing(attempt = 3, CUT)

        val result = machine.onSilence(state)

        result shouldBeEqualTo ended(CUT.copy(clear = MissionClear.NoAnswer(stoppedBy = null)))
    }

    @Test
    fun `GIVEN a clear sent WHEN the mission's ACCEPTED comes THEN the vehicle holds no mission`() {
        val state = State.Clearing(attempt = 2, CUT)

        val result = machine.on(state, ack(MAV_MISSION_ACCEPTED))

        result shouldBeEqualTo ended(CUT.copy(vehicleMayHold = OnBoardMission.Cleared, clear = MissionClear.Cleared))
    }

    @ParameterizedTest(name = "type {0}")
    @CsvSource(
        "1, ERROR",
        "14, DENIED",
        "3, UNSUPPORTED",
    )
    fun `GIVEN a clear sent WHEN the mission's refusal comes THEN it is noted and the running wait goes on`(
        type: Int,
        expected: MissionResult,
    ) {
        val state = State.Clearing(attempt = 1, CUT)

        val result = machine.on(state, ack(type))

        result shouldBeEqualTo Step(State.Clearing(attempt = 1, CUT, refusal = expected))
    }

    @Test
    fun `GIVEN a refusal noted WHEN the mission's ACCEPTED comes within the wait THEN the vehicle holds no mission`() {
        val state = State.Clearing(attempt = 1, CUT, refusal = MissionResult.ERROR)

        val result = machine.on(state, ack(MAV_MISSION_ACCEPTED))

        result shouldBeEqualTo ended(CUT.copy(vehicleMayHold = OnBoardMission.Cleared, clear = MissionClear.Cleared))
    }

    @Test
    fun `GIVEN DENIED noted WHEN the ERROR after it comes THEN the first refusal is kept`() {
        val state = State.Clearing(attempt = 1, CUT, refusal = MissionResult.DENIED)

        val result = machine.on(state, ack(MAV_MISSION_ERROR))

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a refusal noted on the first clear WHEN its wait passes THEN refused with it and nothing sent again`() {
        val state = State.Clearing(attempt = 1, CUT, refusal = MissionResult.DENIED)

        val result = machine.onSilence(state)

        result shouldBeEqualTo ended(CUT.copy(clear = MissionClear.Refused(MissionResult.DENIED)))
    }

    @Test
    fun `GIVEN a refusal noted WHEN the sender stops the clear THEN refused with it`() {
        val state = State.Clearing(attempt = 2, CUT, refusal = MissionResult.ERROR)

        val result = machine.onStop(state, NotSentReason.Replay)

        result shouldBeEqualTo ended(CUT.copy(clear = MissionClear.Refused(MissionResult.ERROR)))
    }

    @Test
    fun `GIVEN a rejected upload clearing WHEN the mission's ACCEPTED comes THEN the vehicle holds no mission`() {
        val rejected = rejected(MissionResult.INVALID_PARAM1, partial(1..1))
        val state = State.Clearing(attempt = 1, rejected)

        val result = machine.on(state, ack(MAV_MISSION_ACCEPTED))

        result shouldBeEqualTo ended(
            rejected.copy(vehicleMayHold = OnBoardMission.Cleared, clear = MissionClear.Cleared),
        )
    }

    @ParameterizedTest(name = "type {0}, mission_type {1}")
    @CsvSource(
        "0, 1",
        "0, 2",
        "1, 1",
        "14, 2",
        "3, 1",
    )
    fun `GIVEN a clear sent WHEN the fence's or rally points' answer comes THEN it is ignored`(
        type: Int,
        missionType: Int,
    ) {
        val state = State.Clearing(attempt = 1, CUT)

        val result = machine.on(state, ack(type, missionType))

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a clear sent WHEN another of the mission's ACKs, a request or telemetry comes THEN it is ignored`() {
        val state = State.Clearing(attempt = 1, CUT)
        val messages = listOf(
            ack(MAV_MISSION_INVALID_SEQUENCE),
            ack(MAV_MISSION_OPERATION_CANCELLED),
            ack(MAV_MISSION_NO_SPACE),
            request(seq = 1),
            requestInt(seq = 1),
        ) + TELEMETRY

        val result = messages.map { machine.on(state, it) }

        result shouldBeEqualTo messages.map { null }
    }

    @Test
    fun `GIVEN the first clear WHEN the sender refuses it THEN the clear is not sent and the mission stays cut`() {
        val state = State.Clearing(attempt = 1, CUT)

        val result = machine.onSendRefused(state, NotSentReason.LinkLost)

        result shouldBeEqualTo ended(CUT.copy(clear = MissionClear.NotSent(NotSentReason.LinkLost)))
    }

    @Test
    fun `GIVEN a later clear WHEN the sender refuses it THEN the clear has no answer with the reason`() {
        val state = State.Clearing(attempt = 2, CUT)

        val result = machine.onSendRefused(state, NotSentReason.LinkLost)

        result shouldBeEqualTo ended(CUT.copy(clear = MissionClear.NoAnswer(NotSentReason.LinkLost)))
    }

    @Tag("REQ-057")
    @Test
    fun `GIVEN a clear sent WHEN a link, session, vehicle, route or key stop comes THEN no answer with the reason`() {
        val state = State.Clearing(attempt = 1, CUT)
        val reasons = listOf(
            NotSentReason.LinkLost,
            NotSentReason.Replay,
            NotSentReason.NotActiveVehicle,
            NotSentReason.RouteChanged,
            NotSentReason.KeyChanged,
        )

        val result = reasons.map { machine.onStop(state, it) }

        result shouldBeEqualTo reasons.map { ended(CUT.copy(clear = MissionClear.NoAnswer(it))) }
    }

    @Tag("REQ-057")
    @Test
    fun `GIVEN a clear sent WHEN an upload gate stops it THEN its wait runs on`() {
        val state = State.Clearing(attempt = 2, CUT, refusal = MissionResult.ERROR)
        val reasons = listOf(
            NotSentReason.Armed,
            NotSentReason.VehicleStateStale,
            NotSentReason.RouteNotValid,
            NotSentReason.HomeMoved,
            NotSentReason.NotArmed,
            NotSentReason.NotLanded,
            NotSentReason.Busy,
            NotSentReason.SendFailed,
        )

        val result = reasons.map { machine.onStop(state, it) }

        result shouldBeEqualTo reasons.map { Step(state) }
    }

    @ParameterizedTest
    @CsvSource("2, 18", "3, 21", "161, 495")
    fun `GIVEN a count WHEN its upload limit is read THEN 12 s for the count and 3 s per item`(
        count: Int,
        seconds: Int,
    ) {
        val result = uploadLimit(count)

        result shouldBeEqualTo seconds.seconds
    }

    @ParameterizedTest
    @CsvSource(
        "1, ERROR",
        "2, UNSUPPORTED_FRAME",
        "3, UNSUPPORTED",
        "4, NO_SPACE",
        "5, INVALID",
        "6, INVALID_PARAM1",
        "7, INVALID_PARAM2",
        "8, INVALID_PARAM3",
        "9, INVALID_PARAM4",
        "10, INVALID_PARAM5_X",
        "11, INVALID_PARAM6_Y",
        "12, INVALID_PARAM7",
        "14, DENIED",
        "15, OPERATION_CANCELLED",
        "16, UNKNOWN",
        "255, UNKNOWN",
    )
    fun `GIVEN a MAV_MISSION_RESULT WHEN read THEN its name from common_xml`(type: Int, expected: MissionResult) {
        val result = missionResultOf(type)

        result shouldBeEqualTo expected
    }

    private fun partial(routeItems: IntRange) = OnBoardMission.Partial(routeItems, count = 3)

    private fun ended(result: UploadResult) = Step(State.Ended(result))

    private fun clearing(result: UploadResult) = Step(State.Clearing(attempt = 1, result), CLEAR, 1.5.seconds)

    private fun outwaiting(result: UploadResult) = Step(State.Outwaiting(result), wait = 9.seconds)

    private companion object {
        const val MAV_MISSION_TYPE_MISSION = 0
        const val MAV_MISSION_TYPE_FENCE = 1
        const val MAV_MISSION_ACCEPTED = 0
        const val MAV_MISSION_ERROR = 1
        const val MAV_MISSION_NO_SPACE = 4
        const val MAV_MISSION_INVALID_PARAM1 = 6
        const val MAV_MISSION_INVALID_SEQUENCE = 13
        const val MAV_MISSION_DENIED = 14
        const val MAV_MISSION_OPERATION_CANCELLED = 15
        const val GCS_SYSTEM = 255
        const val GCS_COMPONENT = 190

        /** The mission only, at the plan's target: never 255 (all), nor the fence or rally points. */
        val CLEAR = MissionClearAll(targetSystem = 1, targetComponent = 1, missionType = 0)

        /** A failure whose count may have reached the vehicle: its previous mission maybe cut. */
        val CUT =
            UploadResult.NoAnswer(stoppedBy = null, OnBoardMission.PreviousCut(count = 3), MissionClear.NotNeeded)

        @JvmStatic
        fun failuresThatMayHaveChangedTheMission(): List<UploadResult> = listOf(
            CUT,
            UploadResult.Failed(BadRequest.OutOfRange(3), OnBoardMission.Partial(1..2, 3), MissionClear.NotNeeded),
            UploadResult.Rejected(MissionResult.DENIED, OnBoardMission.PreviousCut(count = 3), MissionClear.NotNeeded),
        )

        val TELEMETRY: List<MavlinkMessage> =
            listOf(MavlinkMessage.MissionItemReached(seq = 1), MavlinkMessage.ExtendedSysState(0, 1))

        fun request(seq: Int, missionType: Int = MAV_MISSION_TYPE_MISSION) =
            MissionRequest(GCS_SYSTEM, GCS_COMPONENT, seq, missionType)

        fun requestInt(seq: Int) = MissionRequestInt(GCS_SYSTEM, GCS_COMPONENT, seq, MAV_MISSION_TYPE_MISSION)

        fun ack(type: Int, missionType: Int = MAV_MISSION_TYPE_MISSION) =
            MissionAck(GCS_SYSTEM, GCS_COMPONENT, type, missionType, opaqueId = 0)

        fun rejected(result: MissionResult, held: OnBoardMission) =
            UploadResult.Rejected(result, held, MissionClear.NotNeeded)

        fun failed(request: BadRequest, held: OnBoardMission) =
            UploadResult.Failed(request, held, MissionClear.NotNeeded)

        fun noAnswer(stoppedBy: NotSentReason?, held: OnBoardMission) =
            UploadResult.NoAnswer(stoppedBy, held, MissionClear.NotNeeded)

        fun home() = item(seq = 0).copy(frame = 0, command = 16, current = 1)

        fun item(seq: Int) = MissionItemInt(
            targetSystem = 1,
            targetComponent = 1,
            seq = seq,
            frame = 3,
            command = 16,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            x = -353_633_515,
            y = 1_491_652_412,
            z = 10f,
            missionType = 0,
        )
    }
}
