package com.owindev.gcs.core.domain.route.upload

import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-057")
class UploadResultTest {

    private lateinit var failures: (OnBoardMission) -> List<UploadResult>

    @BeforeEach
    fun setUp() {
        failures = { held ->
            listOf(
                UploadResult.Rejected(MissionResult.ERROR, held, MissionClear.NotNeeded),
                UploadResult.Failed(BadRequest.OutOfRange(seq = 9), held, MissionClear.NotNeeded),
                UploadResult.NoAnswer(stoppedBy = null, held, MissionClear.NotNeeded),
            )
        }
    }

    @Test
    fun `GIVEN each thing a failure may leave WHEN asked if it is unknown THEN only a cut or partial mission is`() {
        val held = listOf(
            OnBoardMission.PreviousCut(count = 4),
            OnBoardMission.Partial(routeItems = 1..2, count = 4),
            OnBoardMission.Previous,
            OnBoardMission.Cleared,
        )

        val result = held.map { mission -> failures(mission).map { it.leavesUnknownMission } }

        result shouldBeEqualTo listOf(true, true, false, false).map { unknown -> List(3) { unknown } }
    }

    @Test
    fun `GIVEN each thing a failure may leave WHEN asked if it changed nothing THEN only the previous one says so`() {
        val held = listOf(
            OnBoardMission.Previous,
            OnBoardMission.PreviousCut(count = 4),
            OnBoardMission.Partial(routeItems = 1..2, count = 4),
            OnBoardMission.Cleared,
        )

        val result = held.map { mission -> failures(mission).map { it.changedNothing } }

        result shouldBeEqualTo listOf(true, false, false, false).map { unchanged -> List(3) { unchanged } }
    }

    @Test
    fun `GIVEN a route stored or one that never left WHEN asked THEN neither leaves the mission unknown`() {
        val results = listOf(
            UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Armed)),
            UploadResult.Accepted,
        )

        val result = results.map { it.changedNothing to it.leavesUnknownMission }

        result shouldBeEqualTo listOf(true to false, false to false)
    }
}
