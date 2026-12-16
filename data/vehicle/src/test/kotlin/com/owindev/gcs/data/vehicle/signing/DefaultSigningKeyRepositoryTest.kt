package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.core.domain.signing.SigningKeyState.ACTIVE
import com.owindev.gcs.core.domain.signing.SigningKeyState.ACTIVE_NEW_WAITING
import com.owindev.gcs.core.domain.signing.SigningKeyState.LOADING
import com.owindev.gcs.core.domain.signing.SigningKeyState.NONE
import com.owindev.gcs.core.domain.signing.SigningKeyState.UNREADABLE
import com.owindev.gcs.core.domain.signing.SigningKeyState.UNREADABLE_NEW_WAITING
import com.owindev.gcs.core.domain.signing.SigningKeyState.WAITING
import com.owindev.gcs.data.vehicle.file.temporary
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.security.ProviderException
import java.security.SecureRandom
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInstanceOf
import org.amshove.kluent.shouldNotBeEmpty
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-065")
class DefaultSigningKeyRepositoryTest {

    @TempDir
    lateinit var temp: File

    private val stored get() = File(temp, SigningKeyFile.FILE_NAME)

    private val scope = TestScope()

    private val sealer = SoftwareSealer()

    private val logged = mutableListOf<String>()

    private lateinit var repository: DefaultSigningKeyRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } answers {
            logged += secondArg<String>()
            0
        }
        repository = started()
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN nothing stored WHEN starting THEN it is loading first and no key after`() = scope.runTest {
        val before = repository.state.value

        advanceUntilIdle()

        before shouldBeEqualTo LOADING
        repository.state.value shouldBeEqualTo NONE
    }

    @Test
    fun `GIVEN no key WHEN making one THEN it waits for the vehicle and is the one its text stands for`() =
        scope.runTest {
            val result = repository.make()

            result shouldBeInstanceOf MakeKeyResult.Made::class
            repository.state.value shouldBeEqualTo WAITING
            repository.keys.value.waiting?.toList() shouldBeEqualTo keyOf(result)
        }

    @Test
    fun `GIVEN a key asked for before the stored ones are read WHEN making it THEN the active one is kept`() =
        scope.runTest {
            val active = activeKey()

            val restarted = started().also { it.make() }

            restarted.state.value shouldBeEqualTo ACTIVE_NEW_WAITING
            restarted.activeKey() shouldBeEqualTo active
        }

    @Test
    fun `GIVEN every state WHEN restarting THEN it is the same, keys included`() = scope.runTest {
        val states = listOf<suspend () -> Unit>(
            { },
            { repository.make() },
            { activeKey() },
            { repository.make() },
            { sealer.delete() },
        ).map { change ->
            change()
            val restarted = started()
            advanceUntilIdle()
            restarted
        }

        val result = states.map { it.state.value }

        result shouldBeEqualTo listOf(NONE, WAITING, ACTIVE, ACTIVE_NEW_WAITING, UNREADABLE)
        states[3].activeKey() shouldBeEqualTo repository.activeKey()
        states[3].keys.value.waiting?.toList() shouldBeEqualTo repository.keys.value.waiting?.toList()
    }

    @Test
    fun `GIVEN a key already waiting WHEN making another THEN only the last one waits`() = scope.runTest {
        repository.make()

        val result = repository.make()

        repository.keys.value.waiting?.toList() shouldBeEqualTo keyOf(result)
        repository.state.value shouldBeEqualTo WAITING
    }

    @Test
    fun `GIVEN a waiting key WHEN the vehicle signs with it THEN it is the active one and none waits`() =
        scope.runTest {
            activeKey()
            val made = repository.make()

            val result = repository.activate(keyOf(made).toByteArray())

            result shouldBeEqualTo KeyChangeResult.DONE
            repository.state.value shouldBeEqualTo ACTIVE
            repository.activeKey() shouldBeEqualTo keyOf(made)
        }

    @Test
    fun `GIVEN a waiting key replaced by another WHEN the vehicle signs with the first THEN nothing changes`() =
        scope.runTest {
            val replaced = repository.make()
            val made = repository.make()

            repository.activate(keyOf(replaced).toByteArray())

            repository.state.value shouldBeEqualTo WAITING
            repository.keys.value.waiting?.toList() shouldBeEqualTo keyOf(made)
        }

    @Test
    fun `GIVEN a disk that refuses the change WHEN a key becomes active THEN it is in use and the failure is told`() =
        scope.runTest {
            val made = repository.make()
            stored.temporary.mkdir()

            val result = repository.activate(keyOf(made).toByteArray())

            result shouldBeEqualTo KeyChangeResult.STORAGE_FAILED
            repository.state.value shouldBeEqualTo ACTIVE
            repository.activeKey() shouldBeEqualTo keyOf(made)
        }

    @Test
    fun `GIVEN an active key not stored, nor a later one WHEN the vehicle signs THEN it is stored`() = scope.runTest {
        val made = repository.make()
        stored.temporary.mkdir()
        repository.activate(keyOf(made).toByteArray())
        repository.make()
        stored.temporary.delete()

        val result = repository.activate(keyOf(made).toByteArray())

        result shouldBeEqualTo KeyChangeResult.DONE
        restarted().activeKey() shouldBeEqualTo keyOf(made)
    }

    @Test
    fun `GIVEN a key being stored WHEN the caller is cancelled THEN what is in use is what a restart finds`() =
        scope.runTest {
            val made = repository.make()
            sealer.failures = 2
            val caller = launch { repository.activate(keyOf(made).toByteArray()) }
            advanceTimeBy(300.milliseconds)

            caller.cancel()
            advanceUntilIdle()

            repository.state.value shouldBeEqualTo ACTIVE
            restarted().state.value shouldBeEqualTo ACTIVE
        }

    @Test
    fun `GIVEN a Keystore that fails twice WHEN a key becomes active THEN the third time stores it`() = scope.runTest {
        val made = repository.make()
        sealer.failures = 2

        val result = repository.activate(keyOf(made).toByteArray())

        result shouldBeEqualTo KeyChangeResult.DONE
        restarted().state.value shouldBeEqualTo ACTIVE
    }

    @Test
    fun `GIVEN a Keystore that fails for a moment WHEN starting THEN it is asked again and the key is there`() =
        scope.runTest {
            activeKey()
            sealer.failures = 2

            val result = restarted()

            result.state.value shouldBeEqualTo ACTIVE
        }

    @Test
    fun `GIVEN a Keystore asked again WHEN the key is not read yet THEN it is loading, never no key`() = scope.runTest {
        activeKey()
        sealer.failures = 2
        val restarted = started()

        advanceTimeBy(399.milliseconds)
        runCurrent()

        restarted.state.value shouldBeEqualTo LOADING
    }

    @Test
    fun `GIVEN a Keystore that does not answer and no file WHEN starting THEN the key is unreadable, never none`() =
        scope.runTest {
            sealer.failure = ProviderException()

            val result = restarted()

            result.state.value shouldBeEqualTo UNREADABLE
        }

    @Test
    fun `GIVEN an unreadable key WHEN making another THEN it waits and the old one still counts as unreadable`() =
        scope.runTest {
            activeKey()
            sealer.delete()
            val restarted = restarted()

            val result = restarted.make()

            restarted.state.value shouldBeEqualTo UNREADABLE_NEW_WAITING
            restarted().state.value shouldBeEqualTo UNREADABLE_NEW_WAITING
            restarted.keys.value.waiting?.toList() shouldBeEqualTo keyOf(result)
        }

    @Test
    fun `GIVEN a sealing key that no longer seals WHEN making a key over an unreadable one THEN it gets another`() =
        scope.runTest {
            activeKey()
            sealer.broken = true
            val restarted = restarted()

            val result = restarted.make()

            result shouldBeInstanceOf MakeKeyResult.Made::class
            restarted.state.value shouldBeEqualTo UNREADABLE_NEW_WAITING
        }

    @Test
    fun `GIVEN a lost file and no new sealing key WHEN making a key THEN a restart finds it unreadable, never none`() =
        scope.runTest {
            activeKey()
            stored.delete()
            sealer.exhausted = true
            val restarted = restarted()

            val result = restarted.make()

            result shouldBeEqualTo MakeKeyResult.StorageFailed
            restarted.state.value shouldBeEqualTo UNREADABLE
            restarted().state.value shouldBeEqualTo UNREADABLE
        }

    @Test
    fun `GIVEN a key that only failed for a moment WHEN making another fails THEN the old one is in use again`() =
        scope.runTest {
            activeKey()
            sealer.failure = ProviderException()
            val restarted = restarted()
            sealer.failure = null
            stored.temporary.mkdir()

            val result = restarted.make()

            result shouldBeEqualTo MakeKeyResult.StorageFailed
            restarted.state.value shouldBeEqualTo ACTIVE
        }

    @Test
    fun `GIVEN a key that only failed for a moment WHEN cancelling a new one THEN the old one is not touched`() =
        scope.runTest {
            activeKey()
            sealer.failure = ProviderException()
            val restarted = restarted()
            sealer.failure = null

            restarted.cancelNew()

            restarted().state.value shouldBeEqualTo ACTIVE
        }

    @Test
    fun `GIVEN a key that only failed for a moment WHEN making another THEN the old one is in use again`() =
        scope.runTest {
            val active = activeKey()
            sealer.failure = ProviderException()
            val restarted = restarted()
            sealer.failure = null

            restarted.make()

            restarted.state.value shouldBeEqualTo ACTIVE_NEW_WAITING
            restarted.activeKey() shouldBeEqualTo active
        }

    @Test
    fun `GIVEN a disk that refuses it WHEN making the first key THEN there is none, after a restart too`() =
        scope.runTest {
            stored.temporary.mkdir()

            val result = repository.make()

            result shouldBeEqualTo MakeKeyResult.StorageFailed
            repository.state.value shouldBeEqualTo NONE
            restarted().state.value shouldBeEqualTo NONE
        }

    @Test
    fun `GIVEN a disk that refuses it WHEN making a key over an active one THEN that one stays alone`() =
        scope.runTest {
            val active = activeKey()
            stored.temporary.mkdir()

            val result = repository.make()

            result shouldBeEqualTo MakeKeyResult.StorageFailed
            repository.state.value shouldBeEqualTo ACTIVE
            restarted().activeKey() shouldBeEqualTo active
        }

    @Test
    fun `GIVEN only a waiting key WHEN cancelling it THEN there is no key, after a restart too`() = scope.runTest {
        repository.make()

        val result = repository.cancelNew()

        result shouldBeEqualTo KeyChangeResult.DONE
        sealer.exists() shouldBeEqualTo false
        repository.state.value shouldBeEqualTo NONE
        restarted().state.value shouldBeEqualTo NONE
    }

    @Test
    fun `GIVEN an active key and a new one WHEN cancelling the new one THEN the active one stays`() = scope.runTest {
        val active = activeKey()
        repository.make()

        val result = repository.cancelNew()

        result shouldBeEqualTo KeyChangeResult.DONE
        repository.state.value shouldBeEqualTo ACTIVE
        restarted().activeKey() shouldBeEqualTo active
    }

    @Test
    fun `GIVEN an unreadable key and a new one WHEN cancelling the new one THEN it is unreadable, never no key`() =
        scope.runTest {
            activeKey()
            sealer.delete()
            val restarted = restarted().also { it.make() }

            val result = restarted.cancelNew()

            result shouldBeEqualTo KeyChangeResult.DONE
            restarted.state.value shouldBeEqualTo UNREADABLE
            restarted().state.value shouldBeEqualTo UNREADABLE
        }

    @Test
    fun `GIVEN a disk that refuses it WHEN cancelling the new key THEN both stay`() = scope.runTest {
        activeKey()
        repository.make()
        stored.temporary.mkdir()

        val result = repository.cancelNew()

        result shouldBeEqualTo KeyChangeResult.STORAGE_FAILED
        repository.state.value shouldBeEqualTo ACTIVE_NEW_WAITING
    }

    @Test
    fun `GIVEN an active key alone WHEN cancelling a new one THEN nothing changes`() = scope.runTest {
        activeKey()

        val result = repository.cancelNew()

        result shouldBeEqualTo KeyChangeResult.DONE
        repository.state.value shouldBeEqualTo ACTIVE
    }

    @Test
    fun `GIVEN keys of any kind WHEN removing them THEN there is no key, after a restart too`() = scope.runTest {
        activeKey()
        repository.make()

        val result = repository.remove()

        result shouldBeEqualTo KeyChangeResult.DONE
        repository.state.value shouldBeEqualTo NONE
        restarted().state.value shouldBeEqualTo NONE
    }

    @Test
    fun `GIVEN a Keystore that does not answer WHEN removing the key THEN it is told, and unreadable, never none`() =
        scope.runTest {
            activeKey()
            sealer.failure = ProviderException()

            val result = repository.remove()

            result shouldBeEqualTo KeyChangeResult.STORAGE_FAILED
            repository.state.value shouldBeEqualTo UNREADABLE
        }

    @Test
    fun `GIVEN failures that carry the key WHEN logging them THEN only their kind is there, and no print shows it`() =
        scope.runTest {
            val made = repository.make()
            val secrets = listOf((made as MakeKeyResult.Made).text, keyOf(made).toString())
            sealer.failure = ProviderException(secrets.joinToString())
            repository.make()
            repository.activate(keyOf(made).toByteArray())
            repository.remove()

            val result = logged + "$made $repository ${repository.keys.value}"

            logged.shouldNotBeEmpty()
            result.filter { line -> secrets.any { it in line } } shouldBeEqualTo emptyList()
        }

    private fun started() = DefaultSigningKeyRepository(
        file = SigningKeyFile(temp, sealer),
        random = SecureRandom(),
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
        scope = scope,
    )

    private fun restarted() = started().also { scope.advanceUntilIdle() }

    /** Makes a key active in [repository] and returns it. */
    private suspend fun activeKey(): List<Byte> {
        val key = keyOf(repository.make())
        repository.activate(key.toByteArray())
        return key
    }

    private fun DefaultSigningKeyRepository.activeKey(): List<Byte>? =
        (keys.value.active as? ActiveKey.Held)?.key?.toList()

    private fun keyOf(made: MakeKeyResult): List<Byte> =
        SigningKeyText.keyOf((made as MakeKeyResult.Made).text).toList()
}
