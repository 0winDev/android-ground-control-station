package com.owindev.gcs.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.owindev.gcs.feature.hud.HudScreen
import com.owindev.gcs.feature.map.MapScreen
import com.owindev.gcs.feature.map.RouteEditMap
import com.owindev.gcs.feature.mission.MissionScreen
import com.owindev.gcs.feature.recordings.RecordingsScreen
import com.owindev.gcs.feature.settings.SettingsScreen
import com.owindev.gcs.feature.signing.SigningKeyScreen
import java.io.File

/**
 * The app's screens and how the operator moves between them (ADR 0007). The flight screen is the home; the recordings,
 * the route editor, the signing key and the settings open over it only while [guard] allows it, and the app goes back
 * to the flight screen on its own when a live vehicle arms or a new live emergency is raised, so nothing hides an
 * emergency for longer than a frame.
 */
@Composable
internal fun GcsNavigation(
    onToggleTheme: () -> Unit,
    guard: FlightGuardViewModel,
    onShare: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val backStack = rememberSaveable(saver = BackStackSaver) { mutableStateListOf(Destination.FLIGHT) }
    val mayLeaveFlight by guard.mayLeaveFlight.collectAsStateWithLifecycle()
    LaunchedEffect(mayLeaveFlight, backStack.lastOrNull()) { if (!mayLeaveFlight) backStack.backToFlight() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(guard, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            guard.returnToFlight.collect { backStack.backToFlight() }
        }
    }
    // `null` hides the way out; a tap drawn before a vehicle armed is judged again when it runs.
    val openOverFlight = { destination: Destination ->
        if (mayLeaveFlight) {
            { backStack.openOverFlight(destination, guard.mayLeaveFlight.value) }
        } else {
            null
        }
    }
    NavDisplay(
        backStack = backStack,
        modifier = modifier,
        onBack = { backStack.backToFlight() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = { destination ->
            NavEntry(destination) {
                when (destination) {
                    Destination.FLIGHT -> HudScreen(
                        onToggleTheme = onToggleTheme,
                        onOpenRecordings = openOverFlight(Destination.RECORDINGS),
                        onOpenMission = openOverFlight(Destination.MISSION),
                        onOpenSigningKey = openOverFlight(Destination.SIGNING_KEY),
                        onOpenSettings = openOverFlight(Destination.SETTINGS),
                        map = { insets -> MapScreen(viewportInsets = insets) },
                    )

                    Destination.RECORDINGS -> RecordingsScreen(
                        onBack = { backStack.backToFlight() },
                        onReplayStart = { backStack.backToFlight() },
                        onShare = onShare,
                    )

                    Destination.SIGNING_KEY -> SecureWindow {
                        SigningKeyScreen(onBack = { backStack.backToFlight() })
                    }

                    Destination.SETTINGS -> SettingsScreen(onBack = { backStack.backToFlight() })

                    Destination.MISSION -> MissionScreen(
                        onBack = { backStack.backToFlight() },
                        map = { map, actions ->
                            RouteEditMap(
                                route = map.route,
                                home = map.home,
                                selected = map.selected,
                                session = map.session,
                                violations = map.violations,
                                onTap = actions.onTap,
                                onSelect = actions.onSelect,
                                onMove = actions.onMove,
                            )
                        },
                    )
                }
            }
        },
    )
}
