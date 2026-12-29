package com.owindev.gcs.data.cot

import android.util.Log
import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotOutputRepository
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.domain.cot.CotSettingsRepository
import com.owindev.gcs.core.domain.cot.CotStopReason
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReader
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReading
import com.owindev.gcs.core.transport.SendResult
import com.owindev.gcs.core.transport.UdpSender
import java.net.InetSocketAddress
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * Once per [PERIOD], while the output is on, reads the active vehicle, judges it and sends its event (REQ-070). It
 * only reads, so it never opens the link nor keeps it open, and in the background it goes on for as long as the link
 * does (ADR 0009). A failure is not retried: the next second has its own event. A destination the vehicle turns out to
 * be heard from ends the output, whatever its position: what was saved can become the vehicle's address later.
 *
 * Nothing that goes wrong here may end the app, since that would silence the GCS HEARTBEAT in flight: an unexpected
 * exception ends this output alone. Logs say what failed by its type only: a message could name the destination.
 */
// One parameter per collaborator, as its provider has.
@Suppress("LongParameterList")
internal class CotSender(
    private val settings: CotSettingsRepository,
    private val vehicle: ActiveVehicleReader,
    private val rule: CotPositionRule,
    private val encoder: CotEncoder,
    private val sender: UdpSender,
    private val clock: Clock,
    private val ioDispatcher: CoroutineDispatcher,
) : CotOutput,
    CotOutputRepository {

    private val mutableState = MutableStateFlow<CotOutputState>(CotOutputState.Off)

    override val state: StateFlow<CotOutputState> = mutableState.asStateFlow()

    // On one dispatcher from the judgement to the socket, so nothing waits between them.
    override suspend fun run() = withContext(ioDispatcher) {
        settings.settings.collectLatest { chosen ->
            val destination = chosen.activeDestination
            if (destination == null) mutableState.value = CotOutputState.Off else output(chosen, destination)
        }
    }

    // Any exception, by design: see the class.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun output(chosen: CotSettings, destination: CotDestination) {
        try {
            sender.use { sendUntilOnRoute(chosen, destination) }
            Log.w(TAG, "The Cursor on Target output stopped: its destination is the vehicle's own address")
            mutableState.value = CotOutputState.Stopped(CotStopReason.VEHICLE_ADDRESS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            Log.e(TAG, "The Cursor on Target output stopped: ${e.javaClass.name} at ${e.stackTrace.firstOrNull()}")
            mutableState.value = CotOutputState.Stopped(CotStopReason.UNEXPECTED_ERROR)
        }
    }

    /** Returns once the vehicle is heard from [destination], judged before each event. */
    private suspend fun sendUntilOnRoute(chosen: CotSettings, destination: CotDestination) {
        // An address in digits, so nothing is looked up.
        val to = InetSocketAddress(destination.address, destination.port)
        while (true) {
            val reading = vehicle.read()
            if (reading != null && destination.isOn(reading.route)) return
            sendNow(chosen, reading, to)
            delay(PERIOD)
        }
    }

    private suspend fun sendNow(chosen: CotSettings, reading: ActiveVehicleReading?, to: InetSocketAddress) {
        val event = reading?.let(rule::sendable)?.let { encoder.encode(it, chosen.callsign, clock.instant()) }
        // Turned off or changed since: the new settings are about to take over.
        if (settings.settings.value != chosen) return
        mutableState.value = when (val result = event?.let { sender.send(it, to) }) {
            null -> CotOutputState.WaitingForPosition

            SendResult.Sent -> CotOutputState.Sending

            SendResult.NotOpen -> CotOutputState.NotSent

            is SendResult.Failed -> {
                if (state.value != CotOutputState.NotSent) {
                    Log.w(TAG, "A Cursor on Target event was not sent: ${result.cause.javaClass.name}")
                }
                CotOutputState.NotSent
            }
        }
    }

    companion object {
        val PERIOD: Duration = 1.seconds

        private const val TAG = "CotSender"
    }
}
