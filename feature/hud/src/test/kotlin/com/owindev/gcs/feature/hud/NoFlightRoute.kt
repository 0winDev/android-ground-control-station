package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** An editor with no waypoint yet, for tests that do not look at the route. */
internal fun noFlightRoute(): FlightRouteSource = object : FlightRouteSource {
    override val flightRoute: Flow<FlightRoute> = flowOf(FlightRoute(RouteEditing.newRoute(), name = null))
}

/** No upload asked for. */
internal fun noUploads(): RouteUploadRepository {
    val uploads: RouteUploadRepository = mockk()
    every { uploads.state } returns MutableStateFlow(null)
    return uploads
}
