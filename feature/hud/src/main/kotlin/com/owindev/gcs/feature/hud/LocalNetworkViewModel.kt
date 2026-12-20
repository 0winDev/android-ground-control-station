package com.owindev.gcs.feature.hud

import androidx.lifecycle.ViewModel
import com.owindev.gcs.core.domain.link.LocalNetworkAccess
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a tap on "Allow" does: ask with the system's dialog, or open the app's settings once Android stops asking. */
internal enum class LocalNetworkAction { REQUEST, OPEN_SETTINGS }

/**
 * Asks for the local network permission (#232): the explanation comes first, once per app start, and the system's
 * dialog only on a tap, so the operator is never asked in a loop.
 */
@HiltViewModel
class LocalNetworkViewModel @Inject constructor(private val access: LocalNetworkAccess) : ViewModel() {

    private val explaining = MutableStateFlow(!access.explained)

    /** Whether the explanation is offered; shown only while the link is denied. */
    val explains: StateFlow<Boolean> = explaining.asStateFlow()

    /** [canAskAgain] is Android's `shouldShowRequestPermissionRationale`: false before the first ask, too. */
    internal fun onAllow(canAskAgain: Boolean): LocalNetworkAction {
        val action = when {
            !access.requested || canAskAgain -> LocalNetworkAction.REQUEST
            else -> LocalNetworkAction.OPEN_SETTINGS
        }
        access.markRequested()
        closeExplanation()
        return action
    }

    fun onNotNow() = closeExplanation()

    /** After the system's dialog, or on coming back from the settings: the link reopens if it was allowed. */
    fun onAnswered() = access.refresh()

    private fun closeExplanation() {
        access.markExplained()
        explaining.value = false
    }
}
