package com.owindev.gcs.feature.signing

import app.cash.turbine.testIn
import app.cash.turbine.turbineScope
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.signing.KeyChangeRule
import com.owindev.gcs.core.domain.signing.KeyChangeVerdict
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.testing.MainDispatcherExtension
import com.owindev.gcs.core.testing.coVerifyNever
import com.owindev.gcs.core.testing.coVerifyOnce
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeFalse
import org.amshove.kluent.shouldBeNull
import org.amshove.kluent.shouldBeTrue
import org.amshove.kluent.shouldNotContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-067")
class SigningKeyViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val clock = TestTimeSource()
    private val keyState = MutableStateFlow(SigningKeyState.NONE)
    private val vehicles = MutableStateFlow(mapOf(SYSTEM_1 to vehicle(armed = false)))
    private val repository: SigningKeyRepository = mockk()
    private val vehicleRepository: VehicleRepository = mockk()
    private val allowedOnNoKey = KeyChangeKey(SigningKeyState.NONE, KeyChangeVerdict.ALLOWED)

    private lateinit var viewModel: SigningKeyViewModel

    @BeforeEach
    fun setUp() {
        every { repository.state } returns keyState
        every { vehicleRepository.vehicles } returns vehicles
        viewModel = SigningKeyViewModel(repository, vehicleRepository, KeyChangeRule(LinkLossRule()))
    }

    @Test
    fun `GIVEN no key and a disarmed vehicle heard WHEN observing THEN a key may be made`() = runTest {
        turbineScope {
            val turbine = viewModel.state.testIn(backgroundScope)

            val result = turbine.expectMostRecentItem()

            result shouldBeEqualTo SigningKeyUiState(key = SigningKeyState.NONE, verdict = KeyChangeVerdict.ALLOWED)
            result.offersMake.shouldBeTrue()
        }
    }

    @ParameterizedTest
    @EnumSource(SigningKeyState::class, names = ["NONE", "WAITING", "UNREADABLE", "UNREADABLE_NEW_WAITING"])
    fun `GIVEN no key in use or none readable WHEN observing THEN a key is offered to make`(key: SigningKeyState) =
        runTest {
            turbineScope {
                keyState.value = key

                val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

                result.offersMake.shouldBeTrue()
            }
        }

    @ParameterizedTest
    @EnumSource(SigningKeyState::class, names = ["LOADING", "ACTIVE", "ACTIVE_NEW_WAITING"])
    fun `GIVEN a key in use or not read yet WHEN observing THEN no key is offered to make`(key: SigningKeyState) =
        runTest {
            turbineScope {
                keyState.value = key

                val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

                result.offersMake.shouldBeFalse()
            }
        }

    @Test
    fun `GIVEN the key still being read just before the bound WHEN observing THEN no slow read is told`() = runTest {
        turbineScope {
            keyState.value = SigningKeyState.LOADING
            val state = viewModel.state.testIn(backgroundScope)

            advanceTimeBy(SLOW_READ - 1.milliseconds)

            state.expectMostRecentItem().readingSlowly.shouldBeFalse()
        }
    }

    @Test
    fun `GIVEN the key still being read at the bound WHEN observing THEN the slow read is told`() = runTest {
        turbineScope {
            keyState.value = SigningKeyState.LOADING
            val state = viewModel.state.testIn(backgroundScope)

            advanceTimeBy(SLOW_READ + 1.milliseconds)

            state.expectMostRecentItem().readingSlowly.shouldBeTrue()
        }
    }

    @Test
    fun `GIVEN a slow read WHEN the key is read THEN it is no longer told`() = runTest {
        turbineScope {
            keyState.value = SigningKeyState.LOADING
            val state = viewModel.state.testIn(backgroundScope)
            advanceTimeBy(SLOW_READ + 1.milliseconds)

            keyState.value = SigningKeyState.NONE

            state.expectMostRecentItem().readingSlowly.shouldBeFalse()
        }
    }

    @Test
    fun `GIVEN an active key WHEN observing THEN no key is offered to make in its place`() = runTest {
        turbineScope {
            keyState.value = SigningKeyState.ACTIVE

            val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

            result.offersMake.shouldBeFalse()
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a slide confirmed on the current state WHEN the key is made THEN its text is shown and kept apart`() =
        runTest {
            turbineScope {
                coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onMake(allowedOnNoKey)

                viewModel.keyText.value?.text shouldBeEqualTo TEXT
                state.expectMostRecentItem().toString() shouldNotContain TEXT
            }
        }

    @Tag("REQ-065")
    @Test
    fun `GIVEN the text of a key WHEN printed THEN it is hidden`() {
        val keyText = KeyText(TEXT)

        val result = keyText.toString()

        result shouldNotContain TEXT
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a vehicle armed after the slide started WHEN it is confirmed THEN no key is made`() = runTest {
        vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = true))

        viewModel.onMake(allowedOnNoKey)

        coVerifyNever {
            repository.make()
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the key changed after the slide started WHEN it is confirmed THEN no key is made`() = runTest {
        keyState.value = SigningKeyState.WAITING

        viewModel.onMake(allowedOnNoKey)

        coVerifyNever {
            repository.make()
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the vehicle lost after the slide started WHEN it is confirmed THEN no key is made`() = runTest {
        vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = false, link = VehicleLink.LOST))

        viewModel.onMake(allowedOnNoKey)

        coVerifyNever {
            repository.make()
        }
    }

    @Test
    fun `GIVEN a slide confirmed while armed WHEN nothing changed THEN no key is made`() = runTest {
        vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = true))

        viewModel.onMake(KeyChangeKey(SigningKeyState.NONE, KeyChangeVerdict.VEHICLE_ARMED))

        coVerifyNever {
            repository.make()
        }
    }

    @Test
    fun `GIVEN an active key WHEN a make is confirmed on it THEN no key replaces it`() = runTest {
        keyState.value = SigningKeyState.ACTIVE

        viewModel.onMake(KeyChangeKey(SigningKeyState.ACTIVE, KeyChangeVerdict.ALLOWED))

        coVerifyNever {
            repository.make()
        }
    }

    @Test
    fun `GIVEN no vehicle heard WHEN a make is confirmed on the ground THEN the key is made`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        vehicles.value = emptyMap()

        viewModel.onMake(KeyChangeKey(SigningKeyState.NONE, KeyChangeVerdict.CANNOT_TELL))

        coVerifyOnce {
            repository.make()
        }
    }

    @Test
    fun `GIVEN a key waiting whose text is gone WHEN another is confirmed THEN it is made`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        keyState.value = SigningKeyState.WAITING

        viewModel.onMake(KeyChangeKey(SigningKeyState.WAITING, KeyChangeVerdict.ALLOWED))

        coVerifyOnce {
            repository.make()
        }
    }

    @Test
    fun `GIVEN a key being made WHEN confirmed again THEN it is made once`() = runTest {
        val made = CompletableDeferred<MakeKeyResult>()
        coEvery { repository.make() } coAnswers { made.await() }
        viewModel.onMake(allowedOnNoKey)

        viewModel.onMake(allowedOnNoKey)

        made.complete(MakeKeyResult.Made(TEXT))
        coVerifyOnce {
            repository.make()
        }
    }

    @Test
    fun `GIVEN a key the storage refused WHEN made THEN the failure is shown and no text`() = runTest {
        turbineScope {
            coEvery { repository.make() } returns MakeKeyResult.StorageFailed
            val state = viewModel.state.testIn(backgroundScope)

            viewModel.onMake(allowedOnNoKey)

            state.expectMostRecentItem().makeFailed.shouldBeTrue()
            viewModel.keyText.value.shouldBeNull()
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text shown WHEN the operator is done with it THEN it is gone`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        viewModel.onMake(allowedOnNoKey)

        viewModel.onTextDone()

        viewModel.keyText.value.shouldBeNull()
    }

    private fun vehicle(armed: Boolean, link: VehicleLink = VehicleLink.CONNECTED) = Vehicle(
        state = VehicleState(SYSTEM_1, VehicleType.COPTER, FlightMode.Named("Loiter"), armed = armed),
        link = link,
        lastHeartbeat = clock.markNow(),
        origin = DataOrigin.LIVE,
    )

    private companion object {
        val SYSTEM_1 = SystemId(1)
        val SLOW_READ = 3.seconds
        const val TEXT = "ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ23-4567-ABCD-EFGH-IJKL-MNOP-QRST"
    }
}
