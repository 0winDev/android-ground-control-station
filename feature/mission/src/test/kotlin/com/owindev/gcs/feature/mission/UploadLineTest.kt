package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-057")
class UploadLineTest {

    private lateinit var lines: (UploadStatus) -> List<Int>

    @BeforeEach
    fun setUp() {
        lines = { status -> status.lines(Locale.ENGLISH).map { it.id } }
    }

    @Test
    fun `GIVEN each progress WHEN put in words THEN only an item says its number`() {
        val progress =
            listOf(UploadProgress.Starting, UploadProgress.Item(2, 7), UploadProgress.Stopping, UploadProgress.Clearing)

        val result = progress.map { it.words() }

        result shouldBeEqualTo listOf(
            Words(R.string.mission_upload_starting),
            Words(R.string.mission_upload_item, listOf(2, 7)),
            Words(R.string.mission_upload_stopping),
            Words(R.string.mission_upload_clearing),
        )
    }

    @Test
    fun `GIVEN a partial mission WHEN shown in the editor THEN it says not to fly it`() {
        val status = UploadStatus(PARTIAL, otherRoute = true)

        val result = lines(status)

        result shouldBeEqualTo listOf(R.string.mission_upload_rejected, R.string.mission_upload_do_not_fly_vehicle)
    }

    @Test
    fun `GIVEN a partial mission and then an upload that never left WHEN shown THEN it still says not to fly it`() {
        val status = UploadStatus(NOT_SENT.copy(earlier = listOf(PARTIAL)))

        val result = lines(status)

        result shouldBeEqualTo listOf(R.string.mission_upload_not_sent, R.string.mission_upload_do_not_fly_vehicle)
    }

    @Test
    fun `GIVEN a route stored on one vehicle and a partial one left on another WHEN shown THEN it names the other`() {
        val stored = NOT_SENT.copy(key = CommandKey(SystemId(2), connection = 1), result = UploadResult.Accepted)
        val status = UploadStatus(stored.copy(earlier = listOf(PARTIAL)))

        val result = status.lines(Locale.ENGLISH).last()

        result shouldBeEqualTo Words(R.string.mission_upload_do_not_fly_vehicle, listOf(1))
    }

    @Test
    fun `GIVEN a stored route and a later refusal WHEN shown THEN both are said, and the editor's other route`() {
        val refused = RefusedUpload(UploadKey(KEY, ROUTE, checkNotNull(RouteName.of("Norte"))), ARMED)
        val status = UploadStatus(PARTIAL.copy(result = UploadResult.Accepted), refused, otherRoute = true)

        val result = lines(status)

        result shouldBeEqualTo listOf(
            R.string.mission_upload_not_sent,
            R.string.mission_upload_accepted,
            R.string.mission_upload_other_route,
        )
    }

    private companion object {
        val KEY = CommandKey(SystemId(1), connection = 1)
        val ROUTE = RouteEditing.newRoute()
        val ARMED = UploadNotSentReason.Refused(NotSentReason.Armed)
        val NOT_SENT = UploadState.Ended(KEY, ROUTE, UploadResult.NotSent(ARMED))
        val PARTIAL = UploadState.Ended(
            KEY,
            ROUTE,
            UploadResult.Rejected(
                MissionResult.ERROR,
                OnBoardMission.Partial(routeItems = 2..2, count = 3),
                MissionClear.NoAnswer(stoppedBy = null),
            ),
        )
    }
}
