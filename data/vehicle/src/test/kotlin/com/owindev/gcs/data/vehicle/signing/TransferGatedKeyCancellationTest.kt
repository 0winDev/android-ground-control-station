package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.mission.MissionReads
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Over the real key store: what keeps uploads held off is that a key action, once started, is never cut short. */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-067")
internal class TransferGatedKeyCancellationTest {

    @TempDir
    lateinit var temp: File

    private val scope = TestScope()
    private val admission: KeyActionAdmission = mockk()
    private val reads: MissionReads = mockk()
    private val keyWhenReleased = mutableListOf<SigningKeyState>()
    private lateinit var keys: DefaultSigningKeyRepository

    private lateinit var repository: TransferGatedSigningKeyRepository

    @BeforeEach
    fun setUp() {
        keys = DefaultSigningKeyRepository(
            file = SigningKeyFile(temp, SoftwareSealer()),
            random = SecureRandom(),
            ioDispatcher = StandardTestDispatcher(scope.testScheduler),
            scope = scope,
        )
        every { admission.admitKeyAction() } returns TOKEN
        every { admission.keyActionEnded(TOKEN) } answers { keyWhenReleased += keys.state.value }
        every { reads.downloading } returns MutableStateFlow(false)
        repository = TransferGatedSigningKeyRepository(keys, admission, reads)
    }

    @Test
    fun `GIVEN a removal just started WHEN its caller is cancelled THEN uploads wait until it is done`() =
        scope.runTest {
            repository.make()
            keyWhenReleased.clear()
            val removal = launch(start = CoroutineStart.UNDISPATCHED) { repository.remove() }

            removal.cancel()
            advanceUntilIdle()
            val result = keyWhenReleased.toList()

            result shouldBeEqualTo listOf(SigningKeyState.NONE)
        }

    private companion object {
        val TOKEN = Any()
    }
}
