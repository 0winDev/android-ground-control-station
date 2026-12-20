package com.owindev.gcs.feature.signing

import androidx.lifecycle.ViewModelStore
import app.cash.turbine.testIn
import app.cash.turbine.turbineScope
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.signing.KeyChangeHold
import com.owindev.gcs.core.domain.signing.KeyChangeHoldRepository
import com.owindev.gcs.core.domain.signing.KeyChangeResult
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
import com.owindev.gcs.core.testing.verifyNever
import com.owindev.gcs.core.testing.verifyOnce
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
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
import org.junit.jupiter.params.provider.CsvSource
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
    private val hold = MutableStateFlow<KeyChangeHold?>(null)
    private val holds: KeyChangeHoldRepository = mockk()
    private val clipboard: KeyClipboard = mockk()
    private val allowedOnNoKey = KeyChangeKey(SigningKeyState.NONE, KeyChangeVerdict.ALLOWED)

    private lateinit var viewModel: SigningKeyViewModel

    @BeforeEach
    fun setUp() {
        every { repository.state } returns keyState
        every { vehicleRepository.vehicles } returns vehicles
        every { holds.hold } returns hold
        viewModel = SigningKeyViewModel(
            repository,
            vehicleRepository,
            holds,
            KeyChangeRule(LinkLossRule()),
            clipboard,
        )
    }

    @Test
    fun `GIVEN no key and a disarmed vehicle heard WHEN observing THEN a key may be made`() = runTest {
        turbineScope {
            val turbine = viewModel.state.testIn(backgroundScope)

            val result = turbine.expectMostRecentItem()

            result shouldBeEqualTo SigningKeyUiState(key = SigningKeyState.NONE, verdict = KeyChangeVerdict.ALLOWED)
            result.offers(KeyAction.MAKE).shouldBeTrue()
        }
    }

    @ParameterizedTest
    @EnumSource(SigningKeyState::class, names = ["LOADING"], mode = EnumSource.Mode.EXCLUDE)
    fun `GIVEN a key read, in use or not WHEN observing THEN a key is offered to make`(key: SigningKeyState) = runTest {
        turbineScope {
            keyState.value = key

            val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

            result.offers(KeyAction.MAKE).shouldBeTrue()
        }
    }

    @Test
    fun `GIVEN the key not read yet WHEN observing THEN nothing is offered`() = runTest {
        turbineScope {
            keyState.value = SigningKeyState.LOADING

            val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

            KeyAction.entries.filter(result::offers) shouldBeEqualTo emptyList()
        }
    }

    @ParameterizedTest
    @EnumSource(SigningKeyState::class)
    fun `GIVEN any state WHEN observing THEN cancelling is offered only while a new key waits`(key: SigningKeyState) =
        runTest {
            turbineScope {
                keyState.value = key

                val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

                result.offers(KeyAction.CANCEL_NEW) shouldBeEqualTo (key in NEW_WAITING)
            }
        }

    @ParameterizedTest
    @EnumSource(SigningKeyState::class)
    fun `GIVEN any state WHEN observing THEN removing is offered only while a key may be in use`(
        key: SigningKeyState,
    ) = runTest {
        turbineScope {
            keyState.value = key

            val result = viewModel.state.testIn(backgroundScope).expectMostRecentItem()

            result.offers(KeyAction.REMOVE) shouldBeEqualTo (key in IN_USE_OR_UNREADABLE)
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

    @Tag("REQ-065")
    @Test
    fun `GIVEN a slide confirmed on the current state WHEN the key is made THEN its text is shown and kept apart`() =
        runTest {
            turbineScope {
                coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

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

        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

        coVerifyNever {
            repository.make()
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the key changed after the slide started WHEN it is confirmed THEN no key is made`() = runTest {
        keyState.value = SigningKeyState.WAITING

        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

        coVerifyNever {
            repository.make()
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the vehicle lost after the slide started WHEN it is confirmed THEN no key is made`() = runTest {
        vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = false, link = VehicleLink.LOST))

        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

        coVerifyNever {
            repository.make()
        }
    }

    @ParameterizedTest
    @CsvSource("TRANSFER, TRANSFER_RUNNING", "COMMAND, COMMAND_RUNNING")
    fun `GIVEN a hold WHEN observing THEN no key change is allowed, and the hold is why`(
        held: KeyChangeHold,
        expected: KeyChangeVerdict,
    ) = runTest {
        turbineScope {
            hold.value = held

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().verdict shouldBeEqualTo expected
        }
    }

    @Tag("REQ-050")
    @ParameterizedTest
    @EnumSource(KeyAction::class)
    fun `GIVEN a mission transfer started after the slide started WHEN it is confirmed THEN nothing changes`(
        action: KeyAction,
    ) = runTest {
        keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
        hold.value = KeyChangeHold.TRANSFER

        viewModel.onChange(action, KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED))

        coVerifyNever {
            repository.make()
            repository.cancelNew()
            repository.remove()
        }
    }

    @Tag("REQ-050")
    @ParameterizedTest
    @EnumSource(KeyAction::class)
    fun `GIVEN an arm, take off or start sent after the slide started WHEN it is confirmed THEN nothing changes`(
        action: KeyAction,
    ) = runTest {
        keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
        hold.value = KeyChangeHold.COMMAND

        viewModel.onChange(action, KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED))

        coVerifyNever {
            repository.make()
            repository.cancelNew()
            repository.remove()
        }
    }

    @ParameterizedTest
    @EnumSource(KeyAction::class)
    fun `GIVEN a slide confirmed while a mission transfer runs WHEN nothing changed THEN nothing changes`(
        action: KeyAction,
    ) = runTest {
        keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
        hold.value = KeyChangeHold.TRANSFER
        val confirmed = KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.TRANSFER_RUNNING)

        viewModel.onChange(action, confirmed)

        coVerifyNever {
            repository.make()
            repository.cancelNew()
            repository.remove()
        }
    }

    @ParameterizedTest
    @EnumSource(KeyAction::class)
    fun `GIVEN a slide confirmed while a command holds it WHEN nothing changed THEN nothing changes`(
        action: KeyAction,
    ) = runTest {
        keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
        hold.value = KeyChangeHold.COMMAND
        val confirmed = KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.COMMAND_RUNNING)

        viewModel.onChange(action, confirmed)

        coVerifyNever {
            repository.make()
            repository.cancelNew()
            repository.remove()
        }
    }

    @Test
    fun `GIVEN a transfer the repository saw first WHEN a removal is refused for it THEN no failure is shown`() =
        runTest {
            turbineScope {
                coEvery { repository.remove() } returns KeyChangeResult.HELD
                keyState.value = SigningKeyState.ACTIVE
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onChange(KeyAction.REMOVE, KeyChangeKey(SigningKeyState.ACTIVE, KeyChangeVerdict.ALLOWED))

                state.expectMostRecentItem().failed.shouldBeNull()
            }
        }

    @Test
    fun `GIVEN a transfer the repository saw first WHEN a make is refused for it THEN no failure and no text`() =
        runTest {
            turbineScope {
                coEvery { repository.make() } returns MakeKeyResult.Held
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

                state.expectMostRecentItem().failed.shouldBeNull()
                viewModel.keyText.value.shouldBeNull()
            }
        }

    @Test
    fun `GIVEN a slide confirmed while armed WHEN nothing changed THEN no key is made`() = runTest {
        vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = true))

        viewModel.onChange(KeyAction.MAKE, KeyChangeKey(SigningKeyState.NONE, KeyChangeVerdict.VEHICLE_ARMED))

        coVerifyNever {
            repository.make()
        }
    }

    @Test
    fun `GIVEN an active key WHEN a change is confirmed THEN a key is made, and the repository keeps the active one`() =
        runTest {
            coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
            keyState.value = SigningKeyState.ACTIVE

            viewModel.onChange(KeyAction.MAKE, KeyChangeKey(SigningKeyState.ACTIVE, KeyChangeVerdict.ALLOWED))

            coVerifyOnce {
                repository.make()
            }
        }

    @Test
    fun `GIVEN a new key shown WHEN its cancel is confirmed THEN it is cancelled and its text is gone`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        coEvery { repository.cancelNew() } returns KeyChangeResult.DONE
        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)
        keyState.value = SigningKeyState.WAITING

        viewModel.onChange(KeyAction.CANCEL_NEW, KeyChangeKey(SigningKeyState.WAITING, KeyChangeVerdict.ALLOWED))

        viewModel.keyText.value.shouldBeNull()
        coVerifyOnce {
            repository.cancelNew()
        }
    }

    @Test
    fun `GIVEN an active key WHEN its removal is confirmed THEN it is removed`() = runTest {
        coEvery { repository.remove() } returns KeyChangeResult.DONE
        keyState.value = SigningKeyState.ACTIVE

        viewModel.onChange(KeyAction.REMOVE, KeyChangeKey(SigningKeyState.ACTIVE, KeyChangeVerdict.ALLOWED))

        coVerifyOnce {
            repository.remove()
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a vehicle armed after the slide started WHEN a removal or cancel is confirmed THEN neither runs`() =
        runTest {
            keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
            vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = true))
            val confirmed = KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED)

            viewModel.onChange(KeyAction.REMOVE, confirmed)
            viewModel.onChange(KeyAction.CANCEL_NEW, confirmed)

            coVerifyNever {
                repository.remove()
                repository.cancelNew()
            }
        }

    @Test
    fun `GIVEN a removal confirmed while armed WHEN nothing changed THEN nothing is removed`() = runTest {
        keyState.value = SigningKeyState.ACTIVE
        vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = true))

        viewModel.onChange(KeyAction.REMOVE, KeyChangeKey(SigningKeyState.ACTIVE, KeyChangeVerdict.VEHICLE_ARMED))

        coVerifyNever {
            repository.remove()
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the vehicle lost after the slide started WHEN a cancel is confirmed THEN nothing is cancelled`() =
        runTest {
            keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
            vehicles.value = mapOf(SYSTEM_1 to vehicle(armed = false, link = VehicleLink.LOST))

            viewModel.onChange(
                KeyAction.CANCEL_NEW,
                KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED),
            )

            coVerifyNever {
                repository.cancelNew()
            }
        }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the new key activated after the slide started WHEN its cancel is confirmed THEN nothing is cancelled`() =
        runTest {
            keyState.value = SigningKeyState.ACTIVE

            viewModel.onChange(
                KeyAction.CANCEL_NEW,
                KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED),
            )

            coVerifyNever {
                repository.cancelNew()
            }
        }

    @Test
    fun `GIVEN no key WHEN a removal is confirmed on it THEN nothing is removed`() = runTest {
        viewModel.onChange(KeyAction.REMOVE, allowedOnNoKey)

        coVerifyNever {
            repository.remove()
        }
    }

    @Test
    fun `GIVEN a text shown WHEN a removal the storage refused ends THEN the failure is shown and the text kept`() =
        runTest {
            turbineScope {
                coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
                coEvery { repository.remove() } returns KeyChangeResult.STORAGE_FAILED
                viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)
                keyState.value = SigningKeyState.ACTIVE_NEW_WAITING
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onChange(
                    KeyAction.REMOVE,
                    KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED),
                )

                state.expectMostRecentItem().failed shouldBeEqualTo KeyAction.REMOVE
                viewModel.keyText.value?.text shouldBeEqualTo TEXT
            }
        }

    @Test
    fun `GIVEN no vehicle heard WHEN a make is confirmed on the ground THEN the key is made`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        vehicles.value = emptyMap()

        viewModel.onChange(KeyAction.MAKE, KeyChangeKey(SigningKeyState.NONE, KeyChangeVerdict.CANNOT_TELL))

        coVerifyOnce {
            repository.make()
        }
    }

    @Test
    fun `GIVEN a key waiting whose text is gone WHEN another is confirmed THEN it is made`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        keyState.value = SigningKeyState.WAITING

        viewModel.onChange(KeyAction.MAKE, KeyChangeKey(SigningKeyState.WAITING, KeyChangeVerdict.ALLOWED))

        coVerifyOnce {
            repository.make()
        }
    }

    @Test
    fun `GIVEN a key being made WHEN confirmed again THEN it is made once`() = runTest {
        val made = CompletableDeferred<MakeKeyResult>()
        coEvery { repository.make() } coAnswers { made.await() }
        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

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

            viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

            state.expectMostRecentItem().failed shouldBeEqualTo KeyAction.MAKE
            viewModel.keyText.value.shouldBeNull()
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text shown WHEN the operator is done with it THEN it is gone`() = runTest {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)

        viewModel.onTextDone()

        viewModel.keyText.value.shouldBeNull()
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text shown WHEN the operator copies it THEN it goes to the clipboard and the copy is told`() =
        runTest {
            turbineScope {
                showText()
                every { clipboard.copy(TEXT) } returns COPIED_AT
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onCopy()

                state.expectMostRecentItem().copy shouldBeEqualTo KeyCopy.EMPTIED_LATER
                verifyOnce {
                    clipboard.copy(TEXT)
                }
            }
        }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a clipboard that does not say when the copy came WHEN copied THEN it is told it will not be emptied`() =
        runTest {
            turbineScope {
                showText()
                every { clipboard.copy(TEXT) } returns null
                val state = viewModel.state.testIn(backgroundScope)

                viewModel.onCopy()

                state.expectMostRecentItem().copy shouldBeEqualTo KeyCopy.KEPT
            }
        }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text copied WHEN its key is removed THEN the clipboard is emptied if it still holds it`() = runTest {
        showText()
        every { clipboard.copy(TEXT) } returns COPIED_AT
        every { clipboard.emptyIfStill(COPIED_AT) } just runs
        coEvery { repository.remove() } returns KeyChangeResult.DONE
        viewModel.onCopy()
        keyState.value = SigningKeyState.ACTIVE_NEW_WAITING

        viewModel.onChange(
            KeyAction.REMOVE,
            KeyChangeKey(SigningKeyState.ACTIVE_NEW_WAITING, KeyChangeVerdict.ALLOWED),
        )

        verifyOnce {
            clipboard.emptyIfStill(COPIED_AT)
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text copied WHEN another key is made THEN the clipboard is emptied before it`() = runTest {
        showText()
        every { clipboard.copy(TEXT) } returns COPIED_AT
        every { clipboard.emptyIfStill(COPIED_AT) } just runs
        viewModel.onCopy()
        keyState.value = SigningKeyState.WAITING

        viewModel.onChange(KeyAction.MAKE, KeyChangeKey(SigningKeyState.WAITING, KeyChangeVerdict.ALLOWED))

        verifyOnce {
            clipboard.emptyIfStill(COPIED_AT)
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN no text shown WHEN the operator copies THEN nothing goes to the clipboard`() {
        viewModel.onCopy()

        verifyNever {
            clipboard.copy(any())
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text copied WHEN the operator is done with it THEN the clipboard is emptied if it still holds it`() =
        runTest {
            showText()
            every { clipboard.copy(TEXT) } returns COPIED_AT
            every { clipboard.emptyIfStill(COPIED_AT) } just runs
            viewModel.onCopy()

            viewModel.onTextDone()

            verifyOnce {
                clipboard.emptyIfStill(COPIED_AT)
            }
        }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text copied WHEN the screen is left THEN the clipboard is emptied if it still holds it`() = runTest {
        showText()
        every { clipboard.copy(TEXT) } returns COPIED_AT
        every { clipboard.emptyIfStill(COPIED_AT) } just runs
        viewModel.onCopy()
        val store = ViewModelStore().also { it.put(STORE_KEY, viewModel) }

        store.clear()

        verifyOnce {
            clipboard.emptyIfStill(COPIED_AT)
        }
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN a text not copied WHEN the operator is done with it THEN the clipboard is not touched`() = runTest {
        showText()

        viewModel.onTextDone()

        verifyNever {
            clipboard.emptyIfStill(any())
        }
    }

    private fun showText() {
        coEvery { repository.make() } returns MakeKeyResult.Made(TEXT)
        viewModel.onChange(KeyAction.MAKE, allowedOnNoKey)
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
        const val COPIED_AT = 1_765_000_000_123L
        const val STORE_KEY = "signing"
        val NEW_WAITING = setOf(
            SigningKeyState.WAITING,
            SigningKeyState.ACTIVE_NEW_WAITING,
            SigningKeyState.UNREADABLE_NEW_WAITING,
        )
        val IN_USE_OR_UNREADABLE = setOf(
            SigningKeyState.ACTIVE,
            SigningKeyState.ACTIVE_NEW_WAITING,
            SigningKeyState.UNREADABLE,
            SigningKeyState.UNREADABLE_NEW_WAITING,
        )
        const val TEXT = "ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ23-4567-ABCD-EFGH-IJKL-MNOP-QRST"
    }
}
