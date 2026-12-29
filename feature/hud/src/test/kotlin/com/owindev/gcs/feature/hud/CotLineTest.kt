package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.alert.AlertLevel
import com.owindev.gcs.core.domain.cot.CotOutputRepository
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotStopReason
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-071")
class CotLineTest {

    private val output = MutableStateFlow<CotOutputState>(CotOutputState.Off)
    private val repository: CotOutputRepository = mockk()

    private lateinit var viewModel: HudCotViewModel

    @BeforeEach
    fun setUp() {
        every { repository.state } returns output
        viewModel = HudCotViewModel(repository)
    }

    @Test
    fun `GIVEN the output off WHEN choosing what to say THEN nothing is said`() {
        val result = cotLineOf(viewModel.output.value)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN the output on WHEN choosing what to say THEN is plain, sending or not`() {
        val result = listOf(CotOutputState.Sending, CotOutputState.WaitingForPosition).map(::lineOf)

        result shouldBeEqualTo listOf(CotLine(R.string.hud_cot_sending), CotLine(R.string.hud_cot_waiting))
    }

    @Test
    fun `GIVEN an output that fails or stopped WHEN choosing what to say THEN each is a caution with its reason`() {
        val states = listOf(CotOutputState.NotSent) + CotStopReason.entries.map(CotOutputState::Stopped)

        val result = states.map(::lineOf)

        result shouldBeEqualTo listOf(
            CotLine(R.string.hud_cot_not_sent, AlertLevel.CAUTION),
            CotLine(R.string.hud_cot_stopped_vehicle_address, AlertLevel.CAUTION),
            CotLine(R.string.hud_cot_stopped_error, AlertLevel.CAUTION),
        )
    }

    private fun lineOf(state: CotOutputState): CotLine? {
        output.value = state
        return cotLineOf(viewModel.output.value)
    }
}
