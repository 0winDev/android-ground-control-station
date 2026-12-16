package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.data.vehicle.file.replaceWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * This GCS's signing time (REQ-064, ADR 0012), in units of 10 µs since 2015-01-01 GMT: the highest of the device's
 * [clock], the last one used plus one, the last one stored plus a minute and the highest [heard].
 *
 * Every time used is less than a minute after the stored one, so a restart never uses one again. Three cases break that
 * for a moment rather than hold an RTL back: a disk that refuses it, one that takes longer than [STORE_LIMIT], and a
 * jump [heard] while a frame is leaving. It is stored with a later frame, once no other store is running. [scope] is
 * for the disk, off the main thread.
 */
internal class SigningClock(private val directory: File, private val clock: Clock, private val scope: CoroutineScope) {

    private val file = File(directory, FILE_NAME)
    private val highestHeard = AtomicLong()

    /** What the disk held at the start, read on first use. */
    private val restored by lazy { read() }

    /** The last one used, or what may have been it before the restart. */
    private val last by lazy { AtomicLong(restored + MINUTE - 1) }

    @Volatile
    private var lastStored: Long? = null

    @Volatile
    private var failing = false

    /** Only [prepare] touches it. */
    private var storing: Job? = null

    /** Reads the disk now, so that no frame waits for it later. */
    suspend fun load() = scope.launch { restored }.join()

    /** The time to judge a received frame by; it spends nothing. */
    fun now(): Long = maxOf(deviceTime(), last.get(), highestHeard.get())

    /** The time of a frame with a valid signature. */
    fun heard(timestamp: Long) {
        highestHeard.accumulateAndGet(timestamp, ::maxOf)
    }

    /**
     * Stores the time of the next frame if it is due, before anything else about that frame is decided. Half a minute
     * ahead of the limit nothing waits for the disk; past it, after a jump, the frame waits for [STORE_LIMIT] at most.
     */
    suspend fun prepare() {
        val next = upcoming()
        val sinceStored = next - (lastStored ?: restored)
        if (sinceStored < MINUTE / 2 || next > MAX_TIMESTAMP || storing?.isActive == true) return
        val current = scope.launch { store(next) }
        storing = current
        if (sinceStored < MINUTE) return
        withTimeoutOrNull(STORE_LIMIT) { current.join() } ?: Log.w(TAG, "The signing time is still being stored")
    }

    /**
     * The time to sign the next frame with, never given twice, or `null` past the 48 bits a signature has for it. After
     * [prepare], and from one caller at a time.
     */
    fun next(): Long? {
        val next = upcoming()
        if (next > MAX_TIMESTAMP) return null
        last.set(next)
        return next
    }

    private fun upcoming(): Long = maxOf(deviceTime(), last.get() + 1, highestHeard.get())

    /** 0 for a device set before 2015, or past what a signature can hold. */
    private fun deviceTime(): Long {
        val millis = clock.millis() - EPOCH_MILLIS
        return if (millis in 0..MAX_TIMESTAMP / UNITS_PER_MILLI) millis * UNITS_PER_MILLI else 0
    }

    private fun read(): Long = try {
        if (Files.exists(file.toPath())) timeIn(file.readBytes()) else 0
    } catch (error: IOException) {
        Log.w(TAG, "The signing time cannot be read: ${error.javaClass.simpleName}")
        0
    }

    private fun timeIn(bytes: ByteArray): Long {
        val timestamp = if (bytes.size == Long.SIZE_BYTES) ByteBuffer.wrap(bytes).getLong() else -1
        if (timestamp in 0..MAX_TIMESTAMP) return timestamp
        Log.w(TAG, "The stored signing time is not one: ${bytes.size} bytes")
        return 0
    }

    private fun store(timestamp: Long) {
        try {
            Files.createDirectories(directory.toPath())
            file.replaceWith(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(timestamp).array())
            lastStored = timestamp
            failing = false
        } catch (error: IOException) {
            // Tried again with every frame: logged once per run of failures.
            if (!failing) Log.w(TAG, "The signing time was not stored: ${error.javaClass.simpleName}")
            failing = true
        }
    }

    companion object {
        const val FILE_NAME = "time"

        /** One minute: how far behind a vehicle takes a station it has not heard before. */
        const val MINUTE = 6_000_000L

        const val MAX_TIMESTAMP = 0xFFFF_FFFF_FFFFL

        /** Far above a healthy disk's few ms, far below a command's 1.5 s wait for its answer. */
        val STORE_LIMIT: Duration = 250.milliseconds

        private const val UNITS_PER_MILLI = 100
        private val EPOCH_MILLIS = Instant.parse("2015-01-01T00:00:00Z").toEpochMilli()
        private const val TAG = "SigningClock"
    }
}
