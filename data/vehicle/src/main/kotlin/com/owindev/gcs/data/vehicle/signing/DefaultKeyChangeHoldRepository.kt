package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.KeyChangeHold
import com.owindev.gcs.core.domain.signing.KeyChangeHoldRepository
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import com.owindev.gcs.data.vehicle.mission.MissionReads
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** An upload, its clear's window or a read-back is a transfer; an arm, take off or start in flight a command (#242). */
@Singleton
internal class DefaultKeyChangeHoldRepository @Inject constructor(
    admission: KeyActionAdmission,
    reads: MissionReads,
    @ApplicationScope scope: CoroutineScope,
) : KeyChangeHoldRepository {

    override val hold: StateFlow<KeyChangeHold?> =
        combine(admission.uploading, reads.downloading, admission.commanding, ::holdOf)
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                holdOf(admission.uploading.value, reads.downloading.value, admission.commanding.value),
            )
}

private fun holdOf(uploading: Boolean, reading: Boolean, commanding: Boolean): KeyChangeHold? = when {
    uploading || reading -> KeyChangeHold.TRANSFER
    commanding -> KeyChangeHold.COMMAND
    else -> null
}
