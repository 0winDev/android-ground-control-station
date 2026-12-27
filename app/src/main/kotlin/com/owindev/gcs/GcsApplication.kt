package com.owindev.gcs

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import android.util.Log
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.data.cot.CotOutput
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Hilt's root. The `:core:domain` contracts are bound in the `:data` modules and the app's own settings in
 * `AppModule`.
 */
@HiltAndroidApp
class GcsApplication : Application() {

    @Inject
    lateinit var missionReads: MissionReadRepository

    @Inject
    lateinit var cotOutput: CotOutput

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        logLastExit()
        // Its first observer starts the read-back, and no screen shows it yet (#158).
        missionReads.read
        scope.launch { cotOutput.run() }
    }

    /** The Task Manager's Stop, force stop and an OEM's kill end the background link with no callback (REQ-046). */
    private fun logLastExit() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val exit = getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(packageName, 0, 1)
            .firstOrNull() ?: return
        lastExitNote(exit.reason)?.let { Log.w(TAG, "Last stopped: $it at ${exit.timestamp}") }
    }
}

/** Only the stops that can end the background link while it is needed; the rest are ordinary. */
internal fun lastExitNote(reason: Int): String? = when (reason) {
    ApplicationExitInfo.REASON_USER_REQUESTED -> "by the user (Task Manager or force stop)"
    ApplicationExitInfo.REASON_OTHER -> "by the system (an OEM's battery manager or similar)"
    else -> null
}

private const val TAG = "GcsApplication"
