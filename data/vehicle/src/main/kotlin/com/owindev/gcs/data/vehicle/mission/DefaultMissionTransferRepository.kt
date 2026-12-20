package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.signing.MissionTransferRepository
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** An upload, its clear's window or a read-back downloading (#228); what to offer only, never what is allowed. */
@Singleton
internal class DefaultMissionTransferRepository @Inject constructor(
    admission: KeyActionAdmission,
    reads: MissionReads,
    @ApplicationScope scope: CoroutineScope,
) : MissionTransferRepository {

    override val running: StateFlow<Boolean> = combine(admission.uploading, reads.downloading) { uploading, reading ->
        uploading || reading
    }.stateIn(scope, SharingStarted.Eagerly, admission.uploading.value || reads.downloading.value)
}
