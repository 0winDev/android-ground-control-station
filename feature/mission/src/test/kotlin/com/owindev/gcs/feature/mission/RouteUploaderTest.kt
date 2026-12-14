package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-057")
class RouteUploaderTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val scope = TestScope(mainDispatcher.testDispatcher)
    private val clock = scope.testScheduler.timeSource
    private val routes: SavedRouteRepository = mockk()
    private val check: LiveRouteCheck = mockk()
    private val uploads: RouteUploadRepository = mockk()
    private val commands: CommandRepository = mockk()
    private val reads: MissionReadRepository = mockk()
    private val uploadState = MutableStateFlow<UploadState?>(null)
    private val commandKey = MutableStateFlow<CommandKey?>(KEY)
    private val read = MutableStateFlow<MissionRead>(MissionRead.Unknown(UnknownReason.NotRead))
    private var refusal: UploadNotSentReason? = null
    private val draft = RouteDraft(routes)
    private val state get() = uploader.state.value

    private lateinit var viewModel: MissionViewModel
    private lateinit var uploader: RouteUploader

    @BeforeEach
    fun setUp() {
        every { check.of(any()) } answers { firstArg() }
        every { uploads.state } returns uploadState
        every { uploads.refusalNow(any(), any()) } answers { refusal }
        every { commands.commandKey } returns commandKey
        every { reads.read } returns read
        draft.state.value = MissionUiState(route = ROUTE, name = NAME)
        viewModel = MissionViewModel(draft, check, UploadSources(uploads, commands, reads, MissionComparator()))
        uploader = viewModel.uploader
    }

    @Test
    fun `GIVEN a route with a name WHEN asked to upload THEN it is offered for the vehicle, said unsaved`() =
        scope.runTest {
            observe()

            uploader.onShow()
            val result = state.sheet

            result shouldBeEqualTo UploadSheet.Offer(ROUTE, NAME, unsaved = true, CONFIRMED, refusal = null)
            coVerifyNever {
                uploads.upload(any(), any())
            }
        }

    @Test
    fun `GIVEN a route without a name WHEN asked to upload THEN the name is asked for and nothing is offered`() =
        scope.runTest {
            draft.state.value = MissionUiState(route = ROUTE)
            observe()

            uploader.onShow()
            val result = viewModel.settings.typed

            result shouldBeEqualTo TypedSettings(refused = setOf(SettingField.NAME))
            state.sheet shouldBeEqualTo null
        }

    @Test
    fun `GIVEN an altitude typed and not applied WHEN asked to upload THEN nothing is offered`() = scope.runTest {
        observe()
        viewModel.onItemSelected(item = 1)
        viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "77")

        uploader.onShow()
        val result = state.sheet

        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN an altitude just applied WHEN uploaded at once THEN the new one leaves, not the one drawn`() =
        scope.runTest {
            val applied = ROUTE.copy(
                items = ROUTE.items.toMutableList().also {
                    it[1] =
                        WAYPOINT.copy(altitudeMetres = 77.0)
                },
            )
            coEvery { uploads.upload(KEY, applied) } returns UploadResult.Accepted
            viewModel.onItemSelected(item = 1)
            viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "77")
            viewModel.onApplyTyped(item = 1)

            uploader.onShow()
            uploader.onConfirm(CONFIRMED)
            uploader.onConfirm(CONFIRMED.copy(route = applied))

            coVerifyOnce {
                uploads.upload(KEY, applied)
            }
            coVerifyNever {
                uploads.upload(KEY, ROUTE)
            }
        }

    @Test
    fun `GIVEN a text typed after the sheet was drawn WHEN the slide ends THEN nothing is uploaded`() = scope.runTest {
        uploader.onShow()
        viewModel.settings.askName()
        viewModel.settings.onTyping(SettingField.NAME, "Sur")

        uploader.onConfirm(CONFIRMED)

        coVerifyNever {
            uploads.upload(any(), any())
        }
    }

    @Test
    fun `GIVEN each part of what was confirmed changed WHEN the slide ends THEN nothing is uploaded`() = scope.runTest {
        val outdated = listOf(
            CONFIRMED.copy(command = KEY.copy(connection = 2)),
            CONFIRMED.copy(route = OTHER_ROUTE),
            CONFIRMED.copy(name = OTHER_NAME),
        )
        uploader.onShow()

        outdated.forEach(uploader::onConfirm)

        coVerifyNever {
            uploads.upload(any(), any())
        }
    }

    @Test
    fun `GIVEN the sheet closed WHEN a slide drawn before ends THEN nothing is uploaded`() = scope.runTest {
        uploader.onShow()
        uploader.onClose()

        uploader.onConfirm(CONFIRMED)

        coVerifyNever {
            uploads.upload(any(), any())
        }
    }

    @Test
    fun `GIVEN a gate that closes and opens WHEN nothing else changes THEN the offer follows in half a second`() =
        scope.runTest {
            observe()
            uploader.onShow()

            val result = listOf(ARMED, null).map {
                refusal = it
                advanceTimeBy(501.milliseconds)
                (state.sheet as UploadSheet.Offer).refusal
            }

            result shouldBeEqualTo listOf(ARMED, null)
        }

    @Test
    fun `GIVEN no live vehicle WHEN asked to upload THEN there is nothing to confirm`() = scope.runTest {
        commandKey.value = null
        observe()

        uploader.onShow()
        val result = state.sheet as UploadSheet.Offer

        result.key shouldBeEqualTo null
    }

    @Test
    fun `GIVEN an open confirmation WHEN the connection changes and comes back THEN it closes and stays closed`() =
        scope.runTest {
            observe()
            uploader.onShow()

            val result = listOf(KEY.copy(connection = 2), KEY).map {
                commandKey.value = it
                state.sheet
            }

            result shouldBeEqualTo listOf(null, null)
        }

    @Test
    fun `GIVEN a slide WHEN the upload runs THEN its sheet follows the progress to the result`() = scope.runTest {
        coEvery { uploads.upload(KEY, ROUTE) } coAnswers {
            uploadState.value = UploadState.Running(KEY, ROUTE, UploadProgress.Starting)
            awaitCancellation()
        }
        observe()
        uploader.onShow()

        uploader.onConfirm(CONFIRMED)
        val running = state
        uploadState.value = ACCEPTED
        val result = state

        running.sheet shouldBeEqualTo UploadSheet.Status
        running.status?.upload shouldBeEqualTo UploadState.Running(KEY, ROUTE, UploadProgress.Starting)
        result.sheet shouldBeEqualTo UploadSheet.Status
        result.status?.upload shouldBeEqualTo ACCEPTED
    }

    @Test
    fun `GIVEN a partial mission on board WHEN the next upload is refused at once THEN both are said`() =
        scope.runTest {
            uploadState.value = PARTIAL
            coEvery { uploads.upload(KEY, ROUTE) } returns UploadResult.NotSent(ARMED)
            observe()
            uploader.onShow()

            uploader.onConfirm(CONFIRMED)
            val result = state.status

            result?.refused shouldBeEqualTo RefusedUpload(CONFIRMED, ARMED)
            result?.upload shouldBeEqualTo PARTIAL
            result?.warns shouldBeEqualTo true
            state.sheet shouldBeEqualTo UploadSheet.Status
        }

    @Test
    fun `GIVEN an upload admitted and then refused WHEN it ends THEN it is said once`() = scope.runTest {
        val notSent = UploadResult.NotSent(ARMED)
        coEvery { uploads.upload(KEY, ROUTE) } coAnswers {
            notSent.also { uploadState.value = UploadState.Ended(KEY, ROUTE, it) }
        }
        observe()
        uploader.onShow()

        uploader.onConfirm(CONFIRMED)
        val result = state.status

        result?.refused shouldBeEqualTo null
        result?.upload shouldBeEqualTo UploadState.Ended(KEY, ROUTE, notSent)
    }

    @Test
    fun `GIVEN an upload running WHEN asked to upload THEN it shows instead of another confirmation`() = scope.runTest {
        uploadState.value = UploadState.Running(KEY, ROUTE, UploadProgress.Item(number = 2, count = 3))
        observe()

        uploader.onShow()
        val result = state.sheet

        result shouldBeEqualTo UploadSheet.Status
    }

    @Test
    fun `GIVEN a running upload WHEN the operator stops it THEN the repository is told`() = scope.runTest {
        every { uploads.stop() } just runs

        uploader.onStop()

        verifyOnce {
            uploads.stop()
        }
    }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a result WHEN the vehicle is read THEN it is compared with the route uploaded, with its age`() =
        scope.runTest {
            draft.state.value = MissionUiState(route = OTHER_ROUTE, name = NAME)
            uploadState.value = ACCEPTED
            observe()
            read.value = MissionRead.Read(KEY, missionOf(ROUTE), clock.markNow())

            advanceTimeBy(12.seconds + 1.milliseconds)
            val result = state.status

            result?.readBack shouldBeEqualTo Words(R.string.mission_read_matches)
            result?.readAge shouldBeEqualTo 12.seconds
            result?.otherRoute shouldBeEqualTo true
            result?.otherConnection shouldBeEqualTo false
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a result WHEN the vehicle's connection changes THEN what was read before says nothing of it`() =
        scope.runTest {
            uploadState.value = ACCEPTED
            read.value = MissionRead.Read(KEY, missionOf(ROUTE), clock.markNow())
            observe()

            commandKey.value = KEY.copy(connection = 2)
            val result = state.status

            result?.otherConnection shouldBeEqualTo true
            result?.readBack shouldBeEqualTo Words(R.string.mission_read_not_read)
            result?.readAge shouldBeEqualTo null
            result?.otherRoute shouldBeEqualTo false
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a result on one vehicle WHEN another one holds the same route THEN nothing read is said`() =
        scope.runTest {
            uploadState.value = PARTIAL
            observe()
            commandKey.value = OTHER_VEHICLE
            read.value = MissionRead.Read(OTHER_VEHICLE, missionOf(ROUTE), clock.markNow())

            advanceTimeBy(501.milliseconds)
            val result = state.status

            result?.otherConnection shouldBeEqualTo true
            result?.readBack shouldBeEqualTo null
            result?.readAge shouldBeEqualTo null
        }

    @Test
    fun `GIVEN a stop about to be tapped WHEN the result takes its place THEN the tap does not forget it`() =
        scope.runTest {
            every { uploads.dismiss(ACCEPTED) } answers { uploadState.value = null }
            uploadState.value = UploadState.Running(KEY, ROUTE, UploadProgress.Item(number = 3, count = 3))
            observe()
            uploader.onShowStatus()
            advanceTimeBy(501.milliseconds)
            uploadState.value = ACCEPTED

            uploader.onDismiss(checkNotNull(state.status))
            val early = state
            advanceTimeBy(501.milliseconds)
            uploader.onDismiss(checkNotNull(state.status))
            val result = state

            early.status?.upload shouldBeEqualTo ACCEPTED
            early.sheet shouldBeEqualTo UploadSheet.Status
            result shouldBeEqualTo UploadUiState()
        }

    @Test
    fun `GIVEN the line tapped twice WHEN its sheet opens under the finger THEN nothing is stopped or forgotten`() =
        scope.runTest {
            uploadState.value = ACCEPTED
            observe()
            advanceTimeBy(501.milliseconds)

            uploader.onShowStatus()
            uploader.onStop()
            uploader.onDismiss(checkNotNull(state.status))
            val result = state

            result.sheet shouldBeEqualTo UploadSheet.Status
            result.status?.upload shouldBeEqualTo ACCEPTED
            verifyNever {
                uploads.stop()
            }
        }

    @Test
    fun `GIVEN a sheet opened a moment ago WHEN the stop is tapped THEN the upload is told`() = scope.runTest {
        every { uploads.stop() } just runs
        uploadState.value = UploadState.Running(KEY, ROUTE, UploadProgress.Starting)
        observe()
        uploader.onShowStatus()
        advanceTimeBy(501.milliseconds)

        uploader.onStop()

        verifyOnce {
            uploads.stop()
        }
    }

    @Test
    fun `GIVEN a result WHEN a slide is refused and a tap follows at once THEN nothing is forgotten`() = scope.runTest {
        uploadState.value = ACCEPTED
        coEvery { uploads.upload(KEY, ROUTE) } returns UploadResult.NotSent(ARMED)
        observe()
        uploader.onShow()
        advanceTimeBy(501.milliseconds)
        uploader.onConfirm(CONFIRMED)

        uploader.onDismiss(checkNotNull(state.status))
        val result = state.status

        result?.upload shouldBeEqualTo ACCEPTED
        result?.refused shouldBeEqualTo RefusedUpload(CONFIRMED, ARMED)
    }

    @Test
    fun `GIVEN a slide that uploaded WHEN it confirms again THEN one upload is asked for`() = scope.runTest {
        coEvery { uploads.upload(KEY, ROUTE) } returns UploadResult.NotSent(ARMED)
        observe()
        uploader.onShow()

        repeat(2) { uploader.onConfirm(CONFIRMED) }

        coVerifyOnce {
            uploads.upload(KEY, ROUTE)
        }
    }

    @Test
    fun `GIVEN a scope that starts nothing at once WHEN the slide ends THEN the upload is asked for already`() =
        scope.runTest {
            coEvery { uploads.upload(KEY, ROUTE) } coAnswers { awaitCancellation() }
            val later = backgroundScope + StandardTestDispatcher(testScheduler)
            val sources = UploadSources(uploads, commands, reads, MissionComparator())
            uploader = RouteUploader(draft, sources, later, EditorCover(later), unapplied = { false }, onUnnamed = {})
            uploader.onShow()

            uploader.onConfirm(CONFIRMED)

            coVerifyOnce {
                uploads.upload(KEY, ROUTE)
            }
        }

    @Test
    fun `GIVEN an upload of a closed editor WHEN another opens THEN its progress and its failure show`() =
        scope.runTest {
            val running = UploadState.Running(KEY, ROUTE, UploadProgress.Starting)
            uploadState.value = running
            viewModel = MissionViewModel(draft, check, UploadSources(uploads, commands, reads, MissionComparator()))
            uploader = viewModel.uploader
            observe()

            val result = listOf(running, PARTIAL).map {
                uploadState.value = it
                state.status
            }

            result.map { it?.upload } shouldBeEqualTo listOf(running, PARTIAL)
            result.map { it?.warns } shouldBeEqualTo listOf(false, true)
        }

    @Test
    fun `GIVEN an upload that never left WHEN the editor's route changes THEN it is not called the one uploaded`() =
        scope.runTest {
            uploadState.value = UploadState.Ended(KEY, OTHER_ROUTE, UploadResult.NotSent(ARMED))
            observe()

            val result = state.status

            result?.otherRoute shouldBeEqualTo false
        }

    @Test
    fun `GIVEN the routes' list open WHEN asked to upload at the same time THEN only the list opens`() = scope.runTest {
        every { routes.routes } returns emptyFlow()
        observe()
        viewModel.savedRoutes.onShow()

        uploader.onShow()
        val result = state.sheet

        result shouldBeEqualTo null
        viewModel.savedRoutes.state.value?.asking shouldBeEqualTo null
    }

    @Test
    fun `GIVEN a result and a refusal WHEN dismissed THEN both are forgotten and the sheet closes`() = scope.runTest {
        uploadState.value = ACCEPTED
        every { uploads.dismiss(ACCEPTED) } answers { uploadState.value = null }
        coEvery { uploads.upload(KEY, ROUTE) } returns UploadResult.NotSent(ARMED)
        observe()
        uploader.onShow()
        uploader.onConfirm(CONFIRMED)
        advanceTimeBy(501.milliseconds)

        uploader.onDismiss(checkNotNull(state.status))
        val result = state

        result shouldBeEqualTo UploadUiState()
    }

    @Test
    fun `GIVEN a partial mission, alone or before a refusal WHEN dismissed THEN its warning and its sheet stay`() =
        scope.runTest {
            val notSent = UploadState.Ended(KEY, ROUTE, UploadResult.NotSent(ARMED), earlier = listOf(PARTIAL))
            observe()

            val result = listOf(PARTIAL, notSent).map {
                uploadState.value = it
                uploader.onShowStatus()
                advanceTimeBy(501.milliseconds)
                uploader.onDismiss(checkNotNull(state.status))
                state
            }

            result.map { it.status?.upload } shouldBeEqualTo listOf(PARTIAL, notSent)
            result.map { it.sheet } shouldBeEqualTo List(2) { UploadSheet.Status }
            verifyNever {
                uploads.dismiss(any())
            }
        }

    @Test
    fun `GIVEN a partial mission and a refusal beside it WHEN dismissed THEN both stay`() = scope.runTest {
        uploadState.value = PARTIAL
        coEvery { uploads.upload(KEY, ROUTE) } returns UploadResult.NotSent(ARMED)
        observe()
        uploader.onShow()
        uploader.onConfirm(CONFIRMED)
        advanceTimeBy(501.milliseconds)

        uploader.onDismiss(checkNotNull(state.status))
        val result = state.status

        result?.upload shouldBeEqualTo PARTIAL
        result?.refused shouldBeEqualTo RefusedUpload(CONFIRMED, ARMED)
    }

    @Test
    fun `GIVEN the upload's sheet open WHEN asked for the routes at the same time THEN only the sheet opens`() =
        scope.runTest {
            observe()
            uploader.onShow()

            viewModel.savedRoutes.onShow()
            val result = viewModel.savedRoutes.state.value

            result shouldBeEqualTo null
        }

    @Test
    fun `GIVEN a sheet just closed WHEN a double tap's second tap reaches the map THEN the route stays`() =
        scope.runTest {
            uploader.onShow()
            uploader.onClose()

            viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
            val during = draft.state.value.route
            advanceTimeBy(501.milliseconds)
            viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
            val result = draft.state.value.route

            during shouldBeEqualTo ROUTE
            result.items.size shouldBeEqualTo ROUTE.items.size + 1
        }

    @Test
    fun `GIVEN a confirmation closed by a new connection WHEN the map is tapped later THEN the editor works`() =
        scope.runTest {
            observe()
            uploader.onShow()
            commandKey.value = KEY.copy(connection = 2)
            advanceTimeBy(501.milliseconds)

            viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
            val result = draft.state.value.route

            result.items.size shouldBeEqualTo ROUTE.items.size + 1
        }

    @Test
    fun `GIVEN a confirmation nobody looks at WHEN the screen comes back later THEN it is closed`() = scope.runTest {
        val screen = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { uploader.state.collect {} }
        uploader.onShow()
        screen.cancel()
        advanceTimeBy(5.seconds + 1.milliseconds)

        observe()
        val result = state.sheet

        result shouldBeEqualTo null
    }

    private fun TestScope.observe() {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { uploader.state.collect {} }
        runCurrent()
    }

    private fun missionOf(route: Route) = VehicleMission.Items(route.items.map { VehicleItem.Known(it) })

    private companion object {
        val KEY = CommandKey(SystemId(1), connection = 1)
        val NAME = checkNotNull(RouteName.of("Norte"))
        val OTHER_NAME = checkNotNull(RouteName.of("Sur"))
        val WAYPOINT = RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0)
        val ROUTE = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), WAYPOINT, RouteItem.ReturnToLaunch))
        val OTHER_ROUTE = ROUTE.copy(geofenceRadiusMetres = 100.0)
        val CONFIRMED = UploadKey(KEY, ROUTE, NAME)
        val ACCEPTED = UploadState.Ended(KEY, ROUTE, UploadResult.Accepted)
        val OTHER_VEHICLE = CommandKey(SystemId(2), connection = 2)
        val PARTIAL = UploadState.Ended(
            KEY,
            ROUTE,
            UploadResult.NoAnswer(
                stoppedBy = null,
                OnBoardMission.Partial(routeItems = 2..2, count = 4),
                MissionClear.NoAnswer(stoppedBy = null),
            ),
        )
        val ARMED = UploadNotSentReason.Refused(NotSentReason.Armed)
    }
}
