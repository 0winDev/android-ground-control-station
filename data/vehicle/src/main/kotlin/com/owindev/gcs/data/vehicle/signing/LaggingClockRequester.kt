package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.mavlink.MavlinkMessage.ParamRequestRead
import com.owindev.gcs.data.vehicle.command.MAV_COMP_ID_AUTOPILOT1
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.VehicleTarget
import com.owindev.gcs.data.vehicle.parameter.BatteryParameter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/**
 * Moves on the clock of a vehicle that signs more than a minute behind, with one signed read to the address its frame
 * came from (REQ-066, ADR 0012): ArduPilot takes the time of a signed frame it hears. The only thing sent to a vehicle
 * that is not CONNECTED. Never a HEARTBEAT, which would hold off its GCS failsafe while nothing of it shows.
 */
@Singleton
internal class LaggingClockRequester @Inject constructor(
    private val gate: LinkGate,
    private val sender: GcsMessageSender,
) {

    /** Runs until cancelled, with a pause of [PERIOD] after each read, whatever vehicle or address it went to. */
    suspend fun run() {
        while (true) {
            val target = gate.nextLagging()
            val result = sender.send(readOf(target), target.address, signedOnly = true)
            Log.w(
                TAG,
                "System ${target.systemId.value} is over a minute behind; signed read: ${result::class.simpleName}",
            )
            delay(PERIOD)
        }
    }

    // Changes nothing on the vehicle, and it is read on each connection anyway (#101).
    private fun readOf(target: VehicleTarget) = ParamRequestRead(
        targetSystem = target.systemId.value,
        targetComponent = MAV_COMP_ID_AUTOPILOT1,
        paramId = BatteryParameter.MONITOR.id,
    )

    companion object {
        val PERIOD: Duration = 5.seconds

        private const val TAG = "LaggingClock"
    }
}
