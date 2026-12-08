package com.owindev.gcs.core.domain.route.readback

import kotlinx.coroutines.flow.StateFlow

/** Reads the active vehicle's mission on each connection, after a reboot and after each upload (REQ-058). */
interface MissionReadRepository {

    val read: StateFlow<MissionRead>

    /** Forgets what was read and downloads the mission again, once any running upload ends. */
    fun readAgain()
}
