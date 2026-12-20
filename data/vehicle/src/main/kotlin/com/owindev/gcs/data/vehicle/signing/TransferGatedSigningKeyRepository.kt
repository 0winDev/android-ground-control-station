package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.mission.MissionReads
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow

/**
 * The link's key, changed only between mission transfers (REQ-067, #228): a key action is admitted under the upload's
 * lock, so no upload starts until it ends, and refused while an upload, its clear's window or a read-back runs. A read
 * may start during one: it changes nothing on the vehicle, and a failed one is read again.
 */
@Singleton
internal class TransferGatedSigningKeyRepository @Inject constructor(
    private val keys: DefaultSigningKeyRepository,
    private val admission: KeyActionAdmission,
    private val reads: MissionReads,
) : SigningKeyRepository {

    override val state: StateFlow<SigningKeyState> = keys.state

    override suspend fun make(): MakeKeyResult = admitted(MakeKeyResult.TransferRunning) { keys.make() }

    override suspend fun cancelNew(): KeyChangeResult = admitted(KeyChangeResult.TRANSFER_RUNNING) { keys.cancelNew() }

    override suspend fun remove(): KeyChangeResult = admitted(KeyChangeResult.TRANSFER_RUNNING) { keys.remove() }

    /** The read is checked once uploads are held off, so neither starts unseen in between. */
    private suspend fun <T> admitted(refused: T, action: suspend () -> T): T {
        val token = admission.admitKeyAction() ?: return refused
        try {
            return if (reads.downloading.value) refused else action()
        } finally {
            admission.keyActionEnded(token)
        }
    }
}
