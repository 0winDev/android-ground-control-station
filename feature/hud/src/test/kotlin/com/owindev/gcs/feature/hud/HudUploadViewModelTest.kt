package com.owindev.gcs.feature.hud

import app.cash.turbine.test
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.testing.MainDispatcherExtension
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@Tag("REQ-057")
class HudUploadViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val upload = MutableStateFlow<UploadState?>(null)
    private val uploads: RouteUploadRepository = mockk()

    private lateinit var viewModel: HudUploadViewModel

    @BeforeEach
    fun setUp() {
        every { uploads.state } returns upload
        viewModel = HudUploadViewModel(uploads)
    }

    @Test
    fun `GIVEN an upload WHEN it runs and is accepted THEN shows its vehicle and progress, then nothing`() = runTest {
        viewModel.state.test {
            val before = awaitItem()
            upload.value = UploadState.Running(KEY, ROUTE, ITEM)
            val running = awaitItem()
            upload.value = UploadState.Ended(KEY, ROUTE, UploadResult.Accepted)
            val accepted = awaitItem()

            before shouldBeEqualTo UploadNotice()
            running shouldBeEqualTo UploadNotice(running = RunningUpload(systemId = 1, progress = ITEM))
            accepted shouldBeEqualTo UploadNotice()
        }
    }

    @Test
    fun `GIVEN a mission left incomplete before the screen opened WHEN never observed THEN the first state warns`() {
        upload.value = PARTIAL

        val result = HudUploadViewModel(uploads).state.value

        result shouldBeEqualTo UploadNotice(incompleteOn = listOf(1))
    }

    @Test
    fun `GIVEN a mission left incomplete WHEN another vehicle's upload runs and is accepted THEN it still warns`() =
        runTest {
            viewModel.state.test {
                upload.value = PARTIAL
                skipItems(1)
                val warned = awaitItem()
                upload.value = UploadState.Running(OTHER_VEHICLE, ROUTE, ITEM, earlier = listOf(PARTIAL))
                val running = awaitItem()
                upload.value =
                    UploadState.Ended(OTHER_VEHICLE, ROUTE, UploadResult.Accepted, earlier = listOf(PARTIAL))
                val accepted = awaitItem()

                warned shouldBeEqualTo UploadNotice(incompleteOn = listOf(1))
                running shouldBeEqualTo
                    UploadNotice(running = RunningUpload(systemId = 2, progress = ITEM), incompleteOn = listOf(1))
                accepted shouldBeEqualTo UploadNotice(incompleteOn = listOf(1))
            }
        }

    @Test
    fun `GIVEN two vehicles left incomplete WHEN shown THEN names both in order`() {
        val state = PARTIAL.copy(key = OTHER_VEHICLE, earlier = listOf(PARTIAL))

        val result = state.toNotice()

        result shouldBeEqualTo UploadNotice(incompleteOn = listOf(1, 2))
    }

    @Test
    fun `GIVEN an upload refused and cleared WHEN shown THEN says it did not complete, unlike an accepted one`() {
        val ended = PARTIAL.copy(
            result = UploadResult.Rejected(MissionResult.ERROR, OnBoardMission.Cleared, MissionClear.Cleared),
        )

        val result = ended.toNotice()

        result shouldBeEqualTo UploadNotice(notCompletedOn = 1)
    }

    private companion object {
        val KEY = CommandKey(SystemId(1), connection = 1)
        val OTHER_VEHICLE = CommandKey(SystemId(2), connection = 1)
        val ROUTE = RouteEditing.newRoute()
        val ITEM = UploadProgress.Item(number = 2, count = 3)
        val PARTIAL = UploadState.Ended(
            key = KEY,
            route = ROUTE,
            result = UploadResult.NoAnswer(
                stoppedBy = null,
                vehicleMayHold = OnBoardMission.Partial(routeItems = 1..2, count = 4),
                clear = MissionClear.NoAnswer(stoppedBy = null),
            ),
        )
    }
}
