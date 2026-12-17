package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.signing.LinkSecurityRepository
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

/** Looks at [times] every [PERIOD] instead of at each frame: a flood of them costs the screen nothing (REQ-068). */
@Singleton
internal class DefaultLinkSecurityRepository @Inject constructor(
    private val keys: SigningKeyRepository,
    private val times: FrameTimes,
    private val activeVehicle: ActiveVehicle,
    private val session: LinkSession,
    private val rule: LinkSecurityRule,
) : LinkSecurityRepository {

    override val status: Flow<LinkSecurityStatus> = flow {
        while (true) {
            emit(now())
            delay(PERIOD)
        }
    }.distinctUntilChanged()

    private fun now(): LinkSecurityStatus = when (session.session.value.origin) {
        DataOrigin.REPLAY -> LinkSecurityStatus.UNKNOWN
        DataOrigin.LIVE -> rule.judge(keys.state.value, times.of(activeVehicle.liveSystemId))
    }

    companion object {
        val PERIOD: Duration = 500.milliseconds
    }
}
