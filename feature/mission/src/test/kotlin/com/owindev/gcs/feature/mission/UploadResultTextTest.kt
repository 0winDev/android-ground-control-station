package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.upload.BadRequest
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-057")
class UploadResultTextTest {

    @Test
    fun `GIVEN an upload accepted or never sent WHEN shown THEN it says so and that nothing changed if so`() {
        val results = listOf(
            UploadResult.Accepted,
            UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Armed)),
        )

        val result = results.map { it.words(ROUTE, Locale.ENGLISH) }

        result shouldBeEqualTo listOf(
            listOf(Words(R.string.mission_upload_accepted)),
            listOf(
                Words(R.string.mission_upload_not_sent, listOf(Words(R.string.mission_not_sent_armed))),
                Words(R.string.mission_held_previous),
            ),
        )
    }

    @Test
    fun `GIVEN each failure WHEN shown THEN it says what happened first`() {
        val previous = OnBoardMission.Previous
        val none = MissionClear.NotNeeded
        val results = listOf(
            UploadResult.Rejected(MissionResult.NO_SPACE, previous, none),
            UploadResult.Rejected(MissionResult.OPERATION_CANCELLED, previous, none),
            UploadResult.Failed(BadRequest.OutOfRange(seq = 5), previous, none),
            UploadResult.Failed(BadRequest.OtherMissionType(missionType = 1), previous, none),
            UploadResult.NoAnswer(stoppedBy = null, previous, none),
            UploadResult.NoAnswer(NotSentReason.StoppedByOperator, previous, none),
            UploadResult.NoAnswer(NotSentReason.LinkLost, previous, none),
        )

        val result = results.map { it.words(ROUTE, Locale.ENGLISH).first() }

        result shouldBeEqualTo listOf(
            Words(R.string.mission_upload_rejected, listOf(Words(R.string.mission_result_no_space))),
            Words(R.string.mission_upload_cancelled),
            Words(R.string.mission_upload_failed_item, listOf(5)),
            Words(R.string.mission_upload_failed_type, listOf(1)),
            Words(R.string.mission_upload_no_answer),
            Words(R.string.mission_upload_stopped_by_operator),
            Words(R.string.mission_upload_stopped, listOf(Words(R.string.mission_not_sent_link_lost))),
        )
    }

    @Test
    fun `GIVEN what a failure may leave WHEN shown THEN its items are counted without home`() {
        val held = listOf(
            OnBoardMission.PreviousCut(count = 5),
            OnBoardMission.Partial(routeItems = 0..0, count = 5),
            OnBoardMission.Partial(routeItems = 0..1, count = 5),
            OnBoardMission.Partial(routeItems = 1..1, count = 5),
            OnBoardMission.Partial(routeItems = 1..2, count = 5),
            OnBoardMission.Partial(routeItems = 3..4, count = 5),
            OnBoardMission.Partial(routeItems = 4..5, count = 5),
        )

        val result = held.map { noAnswer(it, MissionClear.NoAnswer(stoppedBy = null))[1] }

        result shouldBeEqualTo listOf(
            Words(R.string.mission_held_previous_cut, listOf(4)),
            Words(R.string.mission_held_previous_cut, listOf(4)),
            Words(R.string.mission_held_previous_cut, listOf(4)),
            Words(R.string.mission_held_previous_cut, listOf(4)),
            Words(R.string.mission_held_partial, listOf(1, 4)),
            Words(R.string.mission_held_partial, listOf(3, 4)),
            Words(R.string.mission_held_whole, listOf(4)),
        )
    }

    @Test
    fun `GIVEN a partial mission not known to be cleared WHEN shown THEN it says why and not to fly it`() {
        val clears = listOf(
            MissionClear.Refused(MissionResult.DENIED),
            MissionClear.NoAnswer(stoppedBy = null),
            MissionClear.NoAnswer(NotSentReason.KeyChanged),
            MissionClear.NotSent(NotSentReason.LinkLost),
        )

        val result = clears.map { noAnswer(PARTIAL, it).drop(2) }

        result shouldBeEqualTo listOf(
            Words(R.string.mission_clear_refused, listOf(Words(R.string.mission_result_denied))),
            Words(R.string.mission_clear_no_answer),
            Words(R.string.mission_clear_stopped, listOf(Words(R.string.mission_not_sent_key_changed))),
            Words(R.string.mission_clear_not_sent, listOf(Words(R.string.mission_not_sent_link_lost))),
        ).map { listOf(it, Words(R.string.mission_upload_do_not_fly)) }
    }

    @Test
    fun `GIVEN a mission untouched or cleared WHEN shown THEN that is all it says of the vehicle`() {
        val left = listOf(
            OnBoardMission.Previous to MissionClear.NotNeeded,
            OnBoardMission.Cleared to MissionClear.Cleared,
        )

        val result = left.map { (held, clear) -> noAnswer(held, clear).drop(1) }

        result shouldBeEqualTo listOf(
            listOf(Words(R.string.mission_held_previous)),
            listOf(Words(R.string.mission_held_none)),
        )
    }

    @Test
    fun `GIVEN every mission result WHEN shown THEN each has its own words and parameters their number`() {
        val results = MissionResult.entries

        val result = results.map { it.words() }

        result.toSet().size shouldBeEqualTo 15
        result.filter { it.id == R.string.mission_result_invalid_parameter }.map { it.args.single() } shouldBeEqualTo
            listOf(1, 2, 3, 4)
    }

    private fun noAnswer(held: OnBoardMission, clear: MissionClear) =
        UploadResult.NoAnswer(stoppedBy = null, held, clear).words(ROUTE, Locale.ENGLISH)

    private companion object {
        val PARTIAL = OnBoardMission.Partial(routeItems = 2..3, count = 5)
        val ROUTE = Route(items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0), RouteItem.ReturnToLaunch))
    }
}
