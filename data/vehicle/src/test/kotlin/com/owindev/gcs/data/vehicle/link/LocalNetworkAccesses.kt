package com.owindev.gcs.data.vehicle.link

import java.io.IOException

/** The local network permission as a test needs it: held by default, on Android 17. */
internal fun localNetworkAccess(
    sdkInt: Int = ANDROID_17_SDK,
    permitted: () -> Boolean = { true },
    isPermissionError: (IOException) -> Boolean = { false },
) = AndroidLocalNetworkAccess(
    sdkInt = sdkInt,
    permitted = permitted,
    isPermissionError = { it is IOException && isPermissionError(it) },
)

internal const val ANDROID_17_SDK = 37
