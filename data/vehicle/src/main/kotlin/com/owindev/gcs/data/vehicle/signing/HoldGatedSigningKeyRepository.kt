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
 * The link's key, changed only while nothing holds it (REQ-067): a key action is admitted under the command service's
 * lock, so no upload (#228), arm, take off or route start (#242) starts until it ends, and refused while one of them,
 * a clear's window or a read-back runs. A read may start during one: it changes nothing on the vehicle, and a failed
 * one is read again.
 */
@Singleton
internal class HoldGatedSigningKeyRepository @Inject constructor(
    private val keys: DefaultSigningKeyRepository,
    private val admission: KeyActionAdmission,
    private val reads: MissionReads,
) : SigningKeyRepository {

    override val state: StateFlow<SigningKeyState> = keys.state

    override suspend fun make(): MakeKeyResult = admitted(MakeKeyResult.Held) { keys.make() }

    override suspend fun cancelNew(): KeyChangeResult = admitted(KeyChangeResult.HELD) { keys.cancelNew() }

    override suspend fun remove(): KeyChangeResult = admitted(KeyChangeResult.HELD) { keys.remove() }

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
