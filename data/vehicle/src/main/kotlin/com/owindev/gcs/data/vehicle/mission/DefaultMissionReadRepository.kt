package com.owindev.gcs.data.vehicle.mission

import android.util.Log
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandSendResult
import com.owindev.gcs.data.vehicle.command.keyedBy
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import java.net.InetSocketAddress
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Reads the active vehicle's mission back as ADR 0010's second diagram says: on each new key, on [readAgain] and when
 * an upload ends, a new read replacing the running one; a failed read again 10 s later, up to [MAX_FAILURES] in a row.
 * Nothing runs until [read] is first read. Each result is logged with the system ID only (MASVS-PRIVACY).
 */
@Singleton
internal class DefaultMissionReadRepository @Inject constructor(
    private val keys: CommandKeys,
    private val sender: GcsMessageSender,
    private val session: LinkSession,
    private val runner: MissionReadRunner,
    private val timeSource: TimeSource.WithComparableMarks,
    @param:ApplicationScope private val scope: CoroutineScope,
) : MissionReadRepository,
    MissionReads {

    private val lock = Any()

    private val mutableRead = MutableStateFlow<MissionRead>(MissionRead.Unknown(UnknownReason.NotRead))

    /** Moved under [lock] by every trigger but a key: a read publishes only while it is the last one asked for. */
    private val asks = MutableStateFlow(0)

    /** Guarded by [lock]. */
    private var uploading = false

    /** Moved under [lock]. */
    private val mutableDownloading = MutableStateFlow(false)
    override val downloading: StateFlow<Boolean> = mutableDownloading.asStateFlow()

    /** When the last read request left; guarded by [lock]. */
    private var lastRequestAt: ComparableTimeMark? = null

    override val read: StateFlow<MissionRead> by lazy {
        scope.launch { follow() }
        mutableRead.asStateFlow()
    }

    override fun readAgain() {
        synchronized(lock) {
            asks.value++
            if (!uploading) mutableRead.value = MissionRead.Unknown(UnknownReason.Reading)
        }
    }

    /**
     * A request in the sender's lock may leave after this, so a download still running waits a whole answer wait;
     * once it returned, the rest of its last request's.
     */
    override fun uploadStarted(): Duration = synchronized(lock) {
        uploading = true
        asks.value++
        mutableRead.value = MissionRead.Unknown(UnknownReason.Uploading)
        val sinceLast = lastRequestAt?.elapsedNow()
        when {
            mutableDownloading.value -> MissionReadMachine.ANSWER_TIMEOUT
            sinceLast == null -> Duration.ZERO
            else -> (MissionReadMachine.ANSWER_TIMEOUT - sinceLast).coerceAtLeast(Duration.ZERO)
        }
    }

    override fun uploadEnded() {
        synchronized(lock) {
            uploading = false
            asks.value++
        }
    }

    private suspend fun follow() {
        combine(keys.commandKey, asks) { key, ask -> key to ask }.collectLatest { (key, ask) ->
            if (key == null) publish(ask, MissionRead.Unknown(UnknownReason.NotRead)) else readOn(key, ask)
        }
    }

    /** Reads until one read is complete or [MAX_FAILURES] in a row failed; any new trigger cancels it. */
    private suspend fun readOn(key: CommandKey, ask: Int) {
        repeat(MAX_FAILURES) { failures ->
            if (failures > 0) delay(RETRY_AFTER)
            val startedAt = timeSource.markNow()
            if (!publish(ask, MissionRead.Unknown(UnknownReason.Reading))) return
            val result = download(key)
            report(key, result, startedAt.elapsedNow())
            val read = when (result) {
                is DownloadResult.Complete -> MissionRead.Read(key, result.mission, startedAt)
                is DownloadResult.Failed -> MissionRead.Unknown(UnknownReason.Failed(result.failure))
            }
            if (!publish(ask, read) || result is DownloadResult.Complete) return
        }
    }

    /**
     * Publishes [read] only if no upload was admitted and nothing asked for a new read since [ask], and a mission only
     * on the key current now: a key change reaches [follow] later.
     */
    private fun publish(ask: Int, read: MissionRead): Boolean = synchronized(lock) {
        val isOnCurrentKey = read !is MissionRead.Read || read.key == keys.currentKey
        val isCurrent = !uploading && asks.value == ask && isOnCurrentKey
        if (isCurrent) mutableRead.value = read
        isCurrent
    }

    /** Neither sends nor listens on a closed route; messages are channelled only while the download runs. */
    private suspend fun download(key: CommandKey): DownloadResult {
        val routes = keys.keyedBy(key)
        val address = when (val route = routes.routeTo(key.systemId)) {
            is CommandRoute.Closed -> return DownloadResult.Failed(ReadFailure.NotSent(route.reason))
            is CommandRoute.Open -> route.address
        }
        val current = session.session.value
        synchronized(lock) { mutableDownloading.value = true }
        try {
            return coroutineScope {
                val messages = Channel<MavlinkMessage>(Channel.UNLIMITED)
                launch(start = CoroutineStart.UNDISPATCHED) {
                    session.messages.collect { received ->
                        if (received.isTransferOf(key.systemId, address, current, routes)) {
                            messages.trySend(received.message)
                        }
                    }
                }
                val result = runner.run(key.systemId, send = { message -> send(message, key, address) }, messages)
                coroutineContext.cancelChildren()
                result
            }
        } finally {
            synchronized(lock) { mutableDownloading.value = false }
        }
    }

    /** Under the sender's lock: no request leaves once an upload is admitted, nor after the key or address changed. */
    private suspend fun send(message: MavlinkMessage, key: CommandKey, address: InetSocketAddress): UploadSend {
        val sent = sender.sendMission(message) {
            if (synchronized(lock) { uploading }) {
                CommandRoute.Closed(NotSentReason.Busy)
            } else {
                keys.keyedBy(key).pinnedTo(key.systemId, address)
            }
        }
        return when (sent) {
            CommandSendResult.Sent -> UploadSend.Sent.also {
                // The vehicle answers no MISSION_ACK.
                if (message !is MissionAck) synchronized(lock) { lastRequestAt = timeSource.markNow() }
            }

            is CommandSendResult.NotSent -> UploadSend.Refused(sent.reason)
        }
    }

    /** The result's kind, why and how long it took, never an item: a position stays out of the log. */
    private fun report(key: CommandKey, result: DownloadResult, took: Duration) {
        val prefix = "Read of system ${key.systemId.value} in $took:"
        when (result) {
            is DownloadResult.Complete -> Log.i(TAG, "$prefix ${result.mission.summary()}")
            is DownloadResult.Failed -> Log.w(TAG, "$prefix failed ${result.failure}")
        }
    }

    private companion object {
        const val TAG = "MissionRead"

        /** Reads in a row that may fail on one key before only a new trigger reads again. */
        const val MAX_FAILURES = 5

        /** Long enough for a short fade, or for another GCS's upload to end or time out (8 s). */
        val RETRY_AFTER: Duration = 10.seconds
    }
}

private fun VehicleMission.summary(): String = when (this) {
    is VehicleMission.Items -> "${items.size} items"
    is VehicleMission.TooLong -> "$count items, too long"
}
