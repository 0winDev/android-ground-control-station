package com.owindev.gcs.core.domain.vehicle

import com.owindev.gcs.core.domain.telemetry.Telemetry

/** The active vehicle as last heard on the live link, both parts from the same link session. */
data class ActiveVehicleReading(val vehicle: Vehicle, val telemetry: Telemetry)

/** Reads the active vehicle once, for work that must never open the link nor keep it open. */
interface ActiveVehicleReader {

    /**
     * What the live link last told of the active vehicle (REQ-020), or `null` in a replay, while the link changes
     * session, or before anything was heard from it. It may be old: judging its age is the caller's job.
     */
    fun read(): ActiveVehicleReading?
}
