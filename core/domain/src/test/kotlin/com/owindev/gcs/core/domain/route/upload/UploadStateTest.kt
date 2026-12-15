package com.owindev.gcs.core.domain.route.upload

import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-057")
class UploadStateTest {

    private lateinit var partial: UploadState.Ended

    @BeforeEach
    fun setUp() {
        partial = UploadState.Ended(KEY, RouteEditing.newRoute(), PARTIAL)
    }

    @Test
    fun `GIVEN a partial mission WHEN its vehicle's next upload ends THEN only one that changed nothing keeps it`() {
        val results = listOf(NOT_SENT, UploadResult.Accepted, PARTIAL)

        val result = results.map { listOf(partial).stillUnresolvedAfter(KEY.copy(connection = 2), it) }

        result shouldBeEqualTo listOf(listOf(partial), emptyList(), emptyList())
    }

    @Test
    fun `GIVEN a partial mission WHEN another vehicle's upload ends THEN it still stands`() {
        val results = listOf(NOT_SENT, UploadResult.Accepted, PARTIAL)

        val result = results.map { listOf(partial).stillUnresolvedAfter(OTHER_VEHICLE, it) }

        result shouldBeEqualTo List(3) { listOf(partial) }
    }

    @Test
    fun `GIVEN two vehicles left partial WHEN asked what is unresolved THEN both are, the last first`() {
        val last = partial.copy(key = OTHER_VEHICLE)

        val result = last.copy(earlier = listOf(partial)).unresolved

        result shouldBeEqualTo listOf(last, partial)
    }

    @Test
    fun `GIVEN an accepted upload after another vehicle's partial one WHEN asked THEN only the other is unresolved`() {
        val accepted = partial.copy(key = OTHER_VEHICLE, result = UploadResult.Accepted, earlier = listOf(partial))

        val result = accepted.unresolved

        result shouldBeEqualTo listOf(partial)
    }

    @Test
    fun `GIVEN an upload running after a partial one WHEN asked what is unresolved THEN the partial one still is`() {
        val running = UploadState.Running(KEY, partial.route, UploadProgress.Starting, earlier = listOf(partial))

        val result = running.unresolved

        result shouldBeEqualTo listOf(partial)
    }

    private companion object {
        val KEY = CommandKey(SystemId(1), connection = 1)
        val OTHER_VEHICLE = CommandKey(SystemId(2), connection = 1)
        val NOT_SENT = UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Armed))
        val PARTIAL = UploadResult.NoAnswer(
            stoppedBy = null,
            vehicleMayHold = OnBoardMission.Partial(routeItems = 1..2, count = 4),
            clear = MissionClear.NotNeeded,
        )
    }
}
