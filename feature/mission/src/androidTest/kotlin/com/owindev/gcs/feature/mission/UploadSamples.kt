package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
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
import kotlin.time.Duration.Companion.seconds

/** The longest of what an upload says. */
internal object UploadSamples {

    val KEY = CommandKey(SystemId(1), connection = 1)
    val NAME = checkNotNull(RouteName.of("Inspección de la línea eléctrica del valle norte, tramo segundo"))
    val ROUTE = Route(
        items = listOf(
            RouteItem.TakeOff(altitudeMetres = 10.0),
            RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0),
            RouteItem.ReturnToLaunch,
        ),
    )
    val RUNNING = UploadState.Running(KEY, ROUTE, UploadProgress.Item(number = 158, count = 160))
    val PARTIAL = UploadStatus(
        upload = UploadState.Ended(
            KEY,
            ROUTE,
            UploadResult.Rejected(
                MissionResult.DENIED,
                OnBoardMission.Partial(routeItems = 3..3, count = 4),
                MissionClear.Refused(MissionResult.ERROR),
            ),
        ),
        readBack = Words(
            R.string.mission_read_differs_more,
            listOf(
                Words(
                    R.string.mission_difference_altitude,
                    listOf(Words(R.string.mission_item_waypoint_number, listOf(1))),
                ),
                9,
            ),
        ),
        readAge = 3725.seconds,
        otherRoute = true,
    )

    fun notSent(reason: NotSentReason) =
        UploadState.Ended(KEY, ROUTE, UploadResult.NotSent(UploadNotSentReason.Refused(reason)))
}
