package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.KeyChangeHold
import com.owindev.gcs.data.vehicle.command.KeyActionAdmission
import com.owindev.gcs.data.vehicle.mission.MissionReads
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
internal class DefaultKeyChangeHoldRepositoryTest {

    private val testScope = TestScope()
    private val uploading = MutableStateFlow(false)
    private val downloading = MutableStateFlow(false)
    private val commanding = MutableStateFlow(false)
    private val admission: KeyActionAdmission = mockk()
    private val reads: MissionReads = mockk()

    private lateinit var repository: DefaultKeyChangeHoldRepository

    @BeforeEach
    fun setUp() {
        every { admission.uploading } returns uploading
        every { admission.commanding } returns commanding
        every { reads.downloading } returns downloading
        repository = DefaultKeyChangeHoldRepository(admission, reads, testScope.backgroundScope)
    }

    @ParameterizedTest
    @CsvSource(
        "true, true, true, TRANSFER",
        "true, false, false, TRANSFER",
        "false, true, false, TRANSFER",
        "false, true, true, TRANSFER",
        "false, false, true, COMMAND",
        "false, false, false, ",
    )
    fun `GIVEN an upload, a read or a command WHEN observing THEN a transfer comes before a command`(
        upload: Boolean,
        read: Boolean,
        command: Boolean,
        expected: KeyChangeHold?,
    ) = testScope.runTest {
        uploading.value = upload
        downloading.value = read
        commanding.value = command

        runCurrent()
        val result = repository.hold.value

        result shouldBeEqualTo expected
    }
}
