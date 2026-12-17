package com.owindev.gcs.data.vehicle.recording

import android.util.Log
import com.owindev.gcs.core.domain.recording.RecordingRule
import com.owindev.gcs.core.mavlink.LogFrame
import com.owindev.gcs.core.mavlink.MavlinkMessages
import com.owindev.gcs.core.mavlink.RawFrame
import com.owindev.gcs.core.mavlink.TlogWriter
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import com.owindev.gcs.data.vehicle.state.HeartbeatMapper
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Records not yet written beyond which new ones are dropped and counted: a few seconds of a busy link. */
internal const val MAX_PENDING_RECORDS = 1024

/**
 * Records each flight to a .tlog in the [folder] (REQ-049): every frame received and sent while a recording is open,
 * each stamped on [clock] when it is handed over, signatures stripped and SETUP_SIGNING left out (ADR 0006).
 *
 * A recording opens with the first HEARTBEAT of the [activeVehicle] (REQ-020), as `yyyy-MM-dd_HH-mm-ss.tlog` in
 * [clock]'s zone. It stays open through link loss, so the gap stays in the log, and closes when the session stops or
 * after [RecordingRule.closeAfterLinkLoss] without a HEARTBEAT from that vehicle, measured on [timeSource]; its next
 * HEARTBEAT then opens a new one. It also closes once it has seen a vehicle armed and then no vehicle has been armed
 * for [RecordingRule.closeAfterDisarmed], by the HEARTBEATs received from each vehicle's autopilot (never this GCS's
 * own); the next frame then opens a new one, in the same queue, so no frame falls between the two. A closed log is
 * synced to the disk.
 *
 * The limit is applied when a recording opens and when it closes (REQ-039): the oldest logs in the [folder] are
 * deleted until all fit in [RecordingRule.maxTotalBytes], never the one being recorded nor the last one closed, named
 * by the [LastClosedMarker] across restarts (the newest on disk when it is missing or damaged). A log a disk failure
 * cut short counts as closed. While open, a recording grows past the limit unchecked: about 1.1 kB/s from ArduCopter
 * SITL, so 256 MiB in some 65 hours.
 *
 * Only the live link feeds it: a replay is never recorded. The callers never wait: frames queue for one writer in
 * [scope] (on a device, on `Dispatchers.IO`), and beyond [MAX_PENDING_RECORDS] they are dropped and counted. A disk
 * failure stops the recording, is logged once, shows in [status] and never reaches the link; the next session tries
 * again.
 */
// One collaborator per concern above; grouping them would only hide that.
@Suppress("LongParameterList")
internal class FlightRecorder(
    private val folder: RecordingsFolder,
    private val rule: RecordingRule,
    private val activeVehicle: ActiveVehicle,
    private val timeSource: TimeSource.WithComparableMarks,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val openOutput: (File) -> OutputStream = ::FileOutputStream,
    private val syncOutput: (OutputStream) -> Unit = ::syncToDisk,
) {

    // Records travel as their bare arrays and controls as objects, so a frame costs nothing beyond its record.
    private val events = Channel<Any>(Channel.UNLIMITED)
    private val pending = AtomicInteger()
    private val droppedCount = AtomicLong()
    private val signedUnknownCount = AtomicLong()
    private val setupSigningCount = AtomicLong()
    private val rejectedCount = AtomicLong()
    private val mutableStatus = MutableStateFlow(RecorderStatus.IDLE)
    private val directory = folder.directory
    private val marker = folder.marker

    /**
     * The latest HEARTBEAT of the active vehicle not yet taken by the writer. One per session, replaced when it stops,
     * so a HEARTBEAT still queued from a stopped session never takes the next session's place.
     */
    @Volatile
    private var latestHeard = AtomicReference<HeardAt?>()

    /** Each vehicle's armed state as its last HEARTBEAT said; only the receive loop touches it. */
    private val armedBySystem = mutableMapOf<Int, Boolean>()

    /** Which session the receive loop is in, so a change still queued from one is never taken in the next. */
    private var generation = 0

    /**
     * The latest arm change of each system ID not yet taken by the writer: one event per system ID at most in the
     * queue, however fast its HEARTBEATs flip, as [latestHeard] does for the active vehicle (at most 255 system IDs).
     */
    private val pendingArmed = PendingArmed()

    private val closedCount = MutableStateFlow(0L)

    /** How many logs have closed since the app started: a close followed at once by the next log still changes it. */
    val closed: StateFlow<Long> = closedCount.asStateFlow()

    private val writer: Job by lazy { scope.launch { write() } }

    /** Whether a log is being written now; [RecorderStatus.FAILED] from a disk failure until a log opens again. */
    val status: StateFlow<RecorderStatus> = mutableStatus.asStateFlow()

    /** What has been left out of the logs since the app started. */
    val stats: RecorderStats
        get() = RecorderStats(
            dropped = droppedCount.get(),
            signedUnknownMessage = signedUnknownCount.get(),
            setupSigning = setupSigningCount.get(),
            rejected = rejectedCount.get(),
        )

    /**
     * A frame the link accepted, with its decoded [message] when it has one; called from the receive loop. Only with
     * [signatureVerified] is a signed frame of an unknown message kept (#208).
     */
    fun received(frame: RawFrame, message: ReceivedMessage?, signatureVerified: Boolean) {
        val atMillis = clock.millis()
        message?.let(HeartbeatMapper::vehicleStateOf)?.let { state ->
            // Marked on arrival, as the vehicle repository marks it, not when the writer gets to it.
            val mark = timeSource.markNow()
            if (state.systemId == activeVehicle.liveSystemId) {
                // The writer needs the first HEARTBEAT's time, to name a log, and the latest one's mark, to close it: a
                // slow disk holds one event in the queue, not one per HEARTBEAT.
                val latest = latestHeard
                if (latest.getAndSet(HeardAt(atMillis, mark)) == null) control(Control.Heard(atMillis, latest))
            }
            // Only a change is queued, after the HEARTBEAT that may open a log, so the log sees it.
            val systemId = state.systemId.value
            if (armedBySystem.put(systemId, state.armed) != state.armed) armedChanged(systemId, state.armed, mark)
        }
        offer(frame.bytes, micros(atMillis), signatureVerified)
    }

    /**
     * A frame the link rejected (REQ-066): only counted, since a log holds no signatures and a forged one would replay
     * as genuine.
     */
    fun rejected() {
        rejectedCount.incrementAndGet()
    }

    fun sent(frame: ByteArray) = offer(frame, micros(clock.millis()), signatureVerified = false)

    /**
     * What was heard before a signing key became active may be forged: no vehicle counts as armed until it says so
     * again, or one that never signs would keep the log open for good. The log goes on. Called from the receive loop.
     */
    fun forgetArmed() {
        val mark = timeSource.markNow()
        armedBySystem.filterValues { it }.keys.forEach { armedChanged(it, armed = false, mark) }
        armedBySystem.clear()
    }

    /** The link session has stopped: the recording closes. Called from the receive loop, after its last frame. */
    fun sessionStopped() {
        latestHeard = AtomicReference()
        armedBySystem.clear()
        pendingArmed.clear()
        generation++
        control(Control.SessionStopped)
    }

    private fun offer(frame: ByteArray, atMicros: Long, signatureVerified: Boolean) {
        when (val loggable = TlogWriter.loggable(frame, MavlinkMessages, signatureVerified)) {
            is LogFrame.Write -> enqueue(TlogWriter.record(atMicros, loggable.bytes))

            LogFrame.SignedUnknownMessage -> signedUnknownCount.incrementAndGet()

            LogFrame.SetupSigning -> setupSigningCount.incrementAndGet()

            // Neither the parser nor the encoder hands out MAVLink 1.
            LogFrame.Mavlink1 -> error("A MAVLink 1 frame reached the recorder")
        }
    }

    private fun enqueue(record: ByteArray) {
        if (pending.incrementAndGet() > MAX_PENDING_RECORDS) {
            pending.decrementAndGet()
            if (droppedCount.getAndIncrement() == 0L) Log.w(TAG, "The flight log fell behind the link; dropping frames")
            return
        }
        writer.start()
        events.trySend(record)
    }

    private fun armedChanged(systemId: Int, armed: Boolean, mark: ComparableTimeMark) {
        if (pendingArmed.offer(systemId, armed, mark, generation)) {
            control(Control.Armed(systemId, generation))
        }
    }

    private fun control(control: Control) {
        writer.start()
        events.trySend(control)
    }

    private suspend fun write() = coroutineScope {
        val state = WriterState()
        val timers = CloseTimers(this)
        for (event in events) {
            when (event) {
                is ByteArray -> {
                    pending.decrementAndGet()
                    state.write(event)
                }

                is Control.Heard -> {
                    val latest = event.latest.getAndSet(null) ?: continue
                    state.lastHeartbeat = latest.mark
                    state.openIfIdle(event.firstAtMillis)
                    timers.closeAfter(rule.closeAfterLinkLoss - latest.mark.elapsedNow())
                }

                Control.TimedOut -> {
                    val since = state.lastHeartbeat?.elapsedNow() ?: Duration.INFINITE
                    if (rule.closesAfter(since)) state.close() else timers.closeAfter(rule.closeAfterLinkLoss - since)
                }

                is Control.Armed -> timers.closeAfterDisarmed(state.armedChanged(event))

                Control.DisarmedTimedOut -> timers.closeAfterDisarmed(state.disarmedTimedOut())

                Control.SessionStopped -> {
                    timers.cancel()
                    state.sessionStopped()
                }
            }
            // Written through once the queue holds no more records, so a crash loses at most what is queued.
            if (pending.get() == 0) state.flush()
            mutableStatus.value = state.status
        }
    }

    /** The writer's state; only the writer coroutine touches it. */
    private inner class WriterState {
        var open: OpenRecording? = null
        var lastHeartbeat: ComparableTimeMark? = null
        var status = RecorderStatus.IDLE

        /** After a disk failure, until the session stops: no log opens. */
        var blocked = false

        /** The vehicles whose last HEARTBEAT said armed. */
        val armedSystems = mutableSetOf<Int>()

        /** Whether the open log has seen a vehicle armed, so a disarm can close it. */
        private var armedSeen = false

        /** Since when no vehicle has been armed, in a log that has seen one; `null` otherwise. */
        var disarmedSince: ComparableTimeMark? = null
            private set

        /** The log closed for the vehicles' disarm: the next record opens the next one. */
        private var openOnNextRecord = false

        /**
         * Applies [event]'s change and returns since when the open log has had no vehicle armed, `null` when it has
         * one. An arm after a disk failure lets the vehicle's next HEARTBEAT open a log again: a new flight is worth
         * recording.
         */
        fun armedChanged(event: Control.Armed): ComparableTimeMark? {
            val systemId = event.systemId
            val change = pendingArmed.take(event) ?: return disarmedSince
            if (change.wasArmed) {
                if (armedSystems.isEmpty()) blocked = false
                armedSeen = open != null
                disarmedSince = null
            }
            if (change.armed) armedSystems += systemId else armedSystems -= systemId
            val closable = open != null && armedSeen
            if (closable && armedSystems.isEmpty() && disarmedSince == null) disarmedSince = change.mark
            return disarmedSince
        }

        /** Closes the log if no vehicle has been armed for the whole margin; otherwise since when, to wait again. */
        fun disarmedTimedOut(): ComparableTimeMark? {
            val since = disarmedSince
            if (since != null && rule.closesAfterDisarmed(since.elapsedNow())) {
                close()
                openOnNextRecord = !blocked
            }
            return disarmedSince
        }

        fun sessionStopped() {
            close()
            blocked = false
            armedSystems.clear()
        }

        fun openIfIdle(atMillis: Long) {
            if (open != null || blocked) return
            openOnNextRecord = false
            armedSeen = armedSystems.isNotEmpty()
            disarmedSince = null
            guarded {
                // Under the folder's lock, so an import never takes the new log's name nor deletes it as it opens.
                val file = folder.locked {
                    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
                    val file = newFile(directory, LocalDateTime.ofInstant(Instant.ofEpochMilli(atMillis), clock.zone))
                    folder.deleteOldest()
                    val output = openOutput(file)
                    open = OpenRecording(file, output, BufferedOutputStream(output))
                    folder.recording = file.name
                    file
                }
                status = RecorderStatus.RECORDING
                Log.i(TAG, "Recording the flight to ${file.name}")
            }
        }

        fun write(record: ByteArray) {
            if (open == null && openOnNextRecord) openIfIdle(millisOf(record))
            val recording = open ?: return
            guarded { recording.stream.write(record) }
        }

        fun flush() {
            val recording = open ?: return
            guarded { recording.stream.flush() }
        }

        fun close() {
            openOnNextRecord = false
            armedSeen = false
            disarmedSince = null
            val recording = open ?: return
            guarded {
                recording.stream.flush()
                // On the disk before it counts as closed: a power cut must not lose a finished flight.
                syncOutput(recording.output)
                recording.stream.close()
                open = null
                status = RecorderStatus.IDLE
                closedCount.update { it + 1 }
                Log.i(TAG, "Recording ${recording.file.name} closed; left out so far: $stats")
                // Protected as the one recorded until the marker names it, so an import in between never deletes it.
                folder.locked {
                    try {
                        closed(recording.file.name)
                    } finally {
                        folder.recording = null
                    }
                    folder.deleteOldest()
                }
            }
        }

        private fun closed(name: String) {
            folder.lastClosed = name
            marker.write(name)
        }

        private inline fun guarded(action: () -> Unit) {
            try {
                action()
            } catch (e: IOException) {
                abandon()
                blocked = true
                status = RecorderStatus.FAILED
                Log.w(TAG, "The flight log failed; recording stopped until the next session", e)
            }
        }

        /** What a failure cut short is still this flight's log: the last one closed, never the first to go. */
        private fun abandon() {
            val recording = open ?: return
            open = null
            runCatchingIo { recording.stream.close() }
            folder.locked {
                if (recording.file.isFile) {
                    folder.lastClosed = recording.file.name
                    runCatchingIo { marker.write(recording.file.name) }
                }
                folder.recording = null
            }
        }
    }

    /** The writer's two close timers; only the writer coroutine touches them. */
    private inner class CloseTimers(private val scope: CoroutineScope) {
        private var linkLoss: Job? = null
        private var disarmed: Job? = null

        fun closeAfter(after: Duration) {
            linkLoss?.cancel()
            linkLoss = after(after, Control.TimedOut)
        }

        /** Times the disarm close from [since]; `null` cancels it. */
        fun closeAfterDisarmed(since: ComparableTimeMark?) {
            disarmed?.cancel()
            disarmed = since?.let { after(rule.closeAfterDisarmed - it.elapsedNow(), Control.DisarmedTimedOut) }
        }

        fun cancel() {
            linkLoss?.cancel()
            disarmed?.cancel()
        }

        private fun after(delay: Duration, control: Control): Job = scope.launch {
            delay(delay)
            events.send(control)
        }
    }

    private class OpenRecording(val file: File, val output: OutputStream, val stream: OutputStream)

    /** A HEARTBEAT of the active vehicle, with when it arrived on both clocks. */
    private class HeardAt(val atMillis: Long, val mark: ComparableTimeMark)

    /** A vehicle's armed state as its latest HEARTBEAT said, when it arrived, and whether it was armed in between. */
    private class ArmedAt(val armed: Boolean, val mark: ComparableTimeMark, val wasArmed: Boolean, val generation: Int)

    /** Shared by the receive loop, which offers, and the writer, which takes. */
    private class PendingArmed {
        private val changes = ConcurrentHashMap<Int, ArmedAt>()

        /**
         * Folds the change into the one still waiting, if any, so an arm between two disarms is never lost to the
         * coalescing; `true` when none was waiting and the writer must be told.
         */
        fun offer(systemId: Int, armed: Boolean, mark: ComparableTimeMark, generation: Int): Boolean {
            var queued = false
            changes.compute(systemId) { _, waiting ->
                queued = waiting != null
                ArmedAt(armed, mark, wasArmed = armed || waiting?.wasArmed == true, generation)
            }
            return !queued
        }

        /** [event]'s change, unless the receive loop has moved to the next session since it was queued. */
        fun take(event: Control.Armed): ArmedAt? {
            var taken: ArmedAt? = null
            changes.compute(event.systemId) { _, waiting ->
                if (waiting?.generation == event.generation) {
                    taken = waiting
                    null
                } else {
                    waiting
                }
            }
            return taken
        }

        fun clear() = changes.clear()
    }

    private sealed interface Control {
        /** The active vehicle was heard, first at [firstAtMillis]; [latest] holds its latest HEARTBEAT. */
        class Heard(val firstAtMillis: Long, val latest: AtomicReference<HeardAt?>) : Control

        data object TimedOut : Control

        /** [systemId]'s armed state changed in session [generation]; the change waits in [pendingArmed]. */
        class Armed(val systemId: Int, val generation: Int) : Control

        data object DisarmedTimedOut : Control

        data object SessionStopped : Control
    }

    private companion object {
        const val TAG = "FlightRecorder"
        const val EXTENSION = ".tlog"
        const val MICROS_PER_MILLI = 1_000L
        const val TIMESTAMP_BYTES = 8
        const val BYTE_MASK = 0xFFL
        val FILE_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

        // A .tlog cannot hold a time before the Unix epoch, and a clock set that far back must not stop the link.
        fun micros(atMillis: Long): Long = atMillis.coerceAtLeast(0) * MICROS_PER_MILLI

        /** When [record] was handed over: its 8-byte big-endian timestamp in µs, as [TlogWriter.record] wrote it. */
        fun millisOf(record: ByteArray): Long {
            var micros = 0L
            for (index in 0 until TIMESTAMP_BYTES) {
                micros = (micros shl Byte.SIZE_BITS) or (record[index].toLong() and BYTE_MASK)
            }
            return micros / MICROS_PER_MILLI
        }

        fun newFile(directory: File, at: LocalDateTime): File {
            val stamp = at.format(FILE_NAME_FORMAT)
            return generateSequence(0) { it + 1 }
                .map { clash -> File(directory, if (clash == 0) "$stamp$EXTENSION" else "${stamp}_$clash$EXTENSION") }
                .first { !it.exists() }
        }

        fun syncToDisk(output: OutputStream) {
            (output as? FileOutputStream)?.fd?.sync()
        }

        inline fun runCatchingIo(action: () -> Unit) {
            try {
                action()
            } catch (_: IOException) {
                // Already failing: the first failure is the one logged.
            }
        }
    }
}

internal enum class RecorderStatus { IDLE, RECORDING, FAILED }

/**
 * Frames left out of the logs: [dropped] behind a slow disk, the two kinds ADR 0006 keeps out, and those [rejected] by
 * the link's key.
 */
internal data class RecorderStats(
    val dropped: Long,
    val signedUnknownMessage: Long,
    val setupSigning: Long,
    val rejected: Long,
)
