package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.core.testing.coVerifyNever
import com.owindev.gcs.core.testing.coVerifyOnce
import com.owindev.gcs.core.testing.verifyNever
import com.owindev.gcs.core.testing.verifyOnce
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.mission.MissionReads
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

@Tag("REQ-067")
internal class TransferGatedSigningKeyRepositoryTest {

    private val keys: DefaultSigningKeyRepository = mockk()
    private val admission: KeyActionAdmission = mockk()
    private val reads: MissionReads = mockk()
    private val downloading = MutableStateFlow(false)

    private lateinit var repository: TransferGatedSigningKeyRepository

    @BeforeEach
    fun setUp() {
        every { keys.state } returns MutableStateFlow(SigningKeyState.ACTIVE)
        every { reads.downloading } returns downloading
        every { admission.keyActionEnded(TOKEN) } just runs
        repository = TransferGatedSigningKeyRepository(keys, admission, reads)
    }

    @ParameterizedTest
    @EnumSource(Action::class)
    fun `GIVEN no transfer WHEN a key action runs THEN it is done, then uploads are let through again`(
        action: Action,
    ) = runTest {
        every { admission.admitKeyAction() } returns TOKEN
        stubDone()

        val result = action.run(repository)

        result shouldBeEqualTo action.done
        coVerifyOnce {
            action.call(keys)
            admission.keyActionEnded(TOKEN)
        }
    }

    @ParameterizedTest
    @EnumSource(Action::class)
    fun `GIVEN an upload or its clear's window WHEN a key action asks THEN it is refused and nothing changes`(
        action: Action,
    ) = runTest {
        every { admission.admitKeyAction() } returns null

        val result = action.run(repository)

        result shouldBeEqualTo action.refused
        coVerifyNever {
            action.call(keys)
        }
        verifyNever {
            admission.keyActionEnded(any())
        }
    }

    @ParameterizedTest
    @EnumSource(Action::class)
    fun `GIVEN a read-back downloading WHEN a key action asks THEN it is refused and uploads are let through again`(
        action: Action,
    ) = runTest {
        every { admission.admitKeyAction() } returns TOKEN
        downloading.value = true

        val result = action.run(repository)

        result shouldBeEqualTo action.refused
        coVerifyNever {
            action.call(keys)
        }
        verifyOnce {
            admission.keyActionEnded(TOKEN)
        }
    }

    @Test
    fun `GIVEN a removal storing WHEN it has not returned THEN uploads are still held off`() = runTest {
        val removed = CompletableDeferred<KeyChangeResult>()
        every { admission.admitKeyAction() } returns TOKEN
        coEvery { keys.remove() } coAnswers { removed.await() }
        val removal = async(start = CoroutineStart.UNDISPATCHED) { repository.remove() }

        val result = removal.isCompleted

        result.shouldBeFalse()
        verifyNever {
            admission.keyActionEnded(any())
        }
        removed.complete(KeyChangeResult.DONE)
        removal.await()
    }

    private fun stubDone() {
        coEvery { keys.make() } returns MADE
        coEvery { keys.cancelNew() } returns KeyChangeResult.DONE
        coEvery { keys.remove() } returns KeyChangeResult.DONE
    }

    enum class Action(val done: Any, val refused: Any) {
        MAKE(MADE, MakeKeyResult.TransferRunning),
        CANCEL_NEW(KeyChangeResult.DONE, KeyChangeResult.TRANSFER_RUNNING),
        REMOVE(KeyChangeResult.DONE, KeyChangeResult.TRANSFER_RUNNING),
        ;

        suspend fun run(repository: TransferGatedSigningKeyRepository): Any = when (this) {
            MAKE -> repository.make()
            CANCEL_NEW -> repository.cancelNew()
            REMOVE -> repository.remove()
        }

        suspend fun call(keys: DefaultSigningKeyRepository): Any = when (this) {
            MAKE -> keys.make()
            CANCEL_NEW -> keys.cancelNew()
            REMOVE -> keys.remove()
        }
    }

    private companion object {
        val TOKEN = Any()
        val MADE = MakeKeyResult.Made("TEXT")
    }
}
