package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.keyedBy
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import javax.inject.Inject

/** A route ready to ask for its upload, or why it is not. */
internal sealed interface PreparedUpload {

    class Ready(val upload: GatedUpload, val plan: MissionUploadPlan) : PreparedUpload

    class Refused(val reason: UploadNotSentReason) : PreparedUpload
}

/** Judges, routes and plans an upload on what is known now, in that order; it sends nothing and takes nothing. */
internal class UploadPreparer @Inject constructor(
    private val keys: CommandKeys,
    private val telemetry: TelemetryStore,
    private val validator: RouteValidator,
) {

    fun prepare(key: CommandKey, route: Route): PreparedUpload {
        val verdict = validator.judge(route, key.systemId, telemetry.telemetry.value)
        val open = keys.keyedBy(key).routeTo(key.systemId)
        val upload = (verdict as? RouteVerdict.Valid)?.let { valid ->
            (open as? CommandRoute.Open)?.let { GatedUpload(key, route, valid.home.value, it.address) }
        }
        val plan = upload?.let(::missionPlanOf)
        return when {
            verdict !is RouteVerdict.Valid -> PreparedUpload.Refused(UploadNotSentReason.NotValid(verdict))
            open is CommandRoute.Closed -> PreparedUpload.Refused(UploadNotSentReason.Refused(open.reason))
            upload == null || plan == null -> PreparedUpload.Refused(UploadNotSentReason.InvalidPlan)
            else -> PreparedUpload.Ready(upload, plan)
        }
    }
}
