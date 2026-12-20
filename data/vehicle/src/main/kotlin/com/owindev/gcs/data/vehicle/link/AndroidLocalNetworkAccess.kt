package com.owindev.gcs.data.vehicle.link

import android.Manifest.permission.ACCESS_LOCAL_NETWORK
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.content.ContextCompat
import com.owindev.gcs.core.domain.link.LocalNetworkAccess
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * `ACCESS_LOCAL_NETWORK` as this device reports it. Measured on Android 17 (#232): without it a bound UDP socket
 * receives nothing and the kernel drops every datagram with no error, so the permission is read, never inferred from
 * the socket. Android documents EPERM for such traffic; none was seen, but one is still judged here.
 */
@Singleton
internal class AndroidLocalNetworkAccess(
    private val sdkInt: Int,
    private val permitted: () -> Boolean,
    private val isPermissionError: (Throwable) -> Boolean,
) : LocalNetworkAccess {

    // Read only from Android 17 on: [read] and [denies] check the SDK first.
    @SuppressLint("InlinedApi")
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        sdkInt = Build.VERSION.SDK_INT,
        permitted = {
            ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
        },
        isPermissionError = ::hasEperm,
    )

    private val mutableGranted = MutableStateFlow(read())

    @Volatile
    override var explained: Boolean = false
        private set

    @Volatile
    override var requested: Boolean = false
        private set

    override val granted: StateFlow<Boolean> = mutableGranted.asStateFlow()

    override fun refresh() {
        mutableGranted.value = read()
    }

    override fun markExplained() {
        explained = true
    }

    override fun markRequested() {
        requested = true
    }

    /**
     * Returns at once if allowed; else cancels [pending], whose state would replace the denial, runs [whileDenied], waits
     * until it is allowed and runs [onceAllowed].
     */
    suspend fun awaitGranted(pending: Job?, whileDenied: () -> Unit, onceAllowed: () -> Unit) {
        if (granted.value) return
        pending?.cancel()
        whileDenied()
        granted.first { it }
        onceAllowed()
    }

    /** Reads the permission again when [failure] [denies] it: after its backoff the link waits, never reopens. */
    fun recheckAfter(failure: IOException) {
        if (denies(failure)) refresh()
    }

    /** An EPERM is the missing permission only where it exists and is not held; anything else stays a failure. */
    fun denies(failure: IOException): Boolean = sdkInt >= ANDROID_17 && !permitted() && isPermissionError(failure)

    private fun read(): Boolean = sdkInt < ANDROID_17 || permitted()
}

private const val ANDROID_17 = Build.VERSION_CODES.CINNAMON_BUN

private fun hasEperm(failure: Throwable): Boolean =
    generateSequence(failure) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.EPERM }
