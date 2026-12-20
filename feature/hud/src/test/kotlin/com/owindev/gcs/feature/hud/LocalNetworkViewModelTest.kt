package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.link.LocalNetworkAccess
import com.owindev.gcs.core.testing.MainDispatcherExtension
import com.owindev.gcs.core.testing.verifyOnce
import io.mockk.Runs as runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@Tag("REQ-005")
class LocalNetworkViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val access: LocalNetworkAccess = mockk()
    private var explained = false
    private var requested = false

    private lateinit var viewModel: LocalNetworkViewModel

    @BeforeEach
    fun setUp() {
        every { access.explained } answers { explained }
        every { access.requested } answers { requested }
        every { access.markExplained() } answers { explained = true }
        every { access.markRequested() } answers { requested = true }
        viewModel = LocalNetworkViewModel(access)
    }

    @Test
    fun `GIVEN the app just started WHEN read THEN the explanation is offered`() {
        val result = viewModel.explains.value

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN never asked WHEN Allow is tapped THEN the system's dialog is asked for and the explanation closes`() {
        val result = viewModel.onAllow(canAskAgain = false)

        result shouldBeEqualTo LocalNetworkAction.REQUEST
        viewModel.explains.value shouldBeEqualTo false
    }

    @Test
    fun `GIVEN asked and Android may ask again WHEN Allow is tapped THEN the system's dialog is asked for`() {
        viewModel.onAllow(canAskAgain = false)

        val result = viewModel.onAllow(canAskAgain = true)

        result shouldBeEqualTo LocalNetworkAction.REQUEST
    }

    @Test
    fun `GIVEN asked and Android stopped asking WHEN Allow is tapped THEN the app's settings open`() {
        viewModel.onAllow(canAskAgain = false)

        val result = viewModel.onAllow(canAskAgain = false)

        result shouldBeEqualTo LocalNetworkAction.OPEN_SETTINGS
    }

    @Test
    fun `GIVEN the explanation offered WHEN the operator says not now THEN it is not offered again`() {
        viewModel.onNotNow()

        val result = LocalNetworkViewModel(access).explains.value

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN the explanation dismissed with not now WHEN Allow is tapped THEN the system's dialog is asked for`() {
        viewModel.onNotNow()

        val result = viewModel.onAllow(canAskAgain = false)

        result shouldBeEqualTo LocalNetworkAction.REQUEST
    }

    @Test
    fun `GIVEN the system's dialog answered WHEN the answer comes THEN the permission is read again`() {
        every { access.refresh() } just runs

        viewModel.onAnswered()

        verifyOnce {
            access.refresh()
        }
    }
}
