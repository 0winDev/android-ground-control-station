package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-067")
internal class DefaultMissionTransferRepositoryTest {

    private val testScope = TestScope()
    private val uploading = MutableStateFlow(false)
    private val downloading = MutableStateFlow(false)
    private val admission: KeyActionAdmission = mockk()
    private val reads: MissionReads = mockk()

    private lateinit var repository: DefaultMissionTransferRepository

    @BeforeEach
    fun setUp() {
        every { admission.uploading } returns uploading
        every { reads.downloading } returns downloading
        repository = DefaultMissionTransferRepository(admission, reads, testScope.backgroundScope)
    }

    @ParameterizedTest
    @CsvSource("true, true, true", "true, false, true", "false, true, true", "false, false, false")
    fun `GIVEN an upload or a read WHEN observing THEN a transfer runs while either does`(
        upload: Boolean,
        read: Boolean,
        expected: Boolean,
    ) = testScope.runTest {
        uploading.value = upload
        downloading.value = read

        runCurrent()
        val result = repository.running.value

        result shouldBeEqualTo expected
    }
}
