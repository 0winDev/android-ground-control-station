package com.owindev.gcs.feature.mission

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteEdit
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointAdded
import com.owindev.gcs.core.domain.telemetry.Home

@Preview(widthDp = 360, heightDp = 640)
@Composable
private fun MissionPhonePreview() {
    MissionPreview()
}

@Preview(widthDp = 1280, heightDp = 800)
@Composable
private fun MissionTabletPreview() {
    MissionPreview()
}

@Composable
private fun MissionPreview() {
    val route = (
        RouteEditing.newRoute().withWaypointAdded(
            latitude = -35.3620,
            longitude = 149.1660,
        ) as RouteEdit.Edited
        ).route
    GcsTheme {
        MissionContent(
            state = MissionUiState(
                route = route,
                home = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0),
                selected = 1,
            ),
            typed = Typed(item = { TypedItem() }, settings = { null }),
            actions = MissionActions(
                onBack = {},
                onDelete = {},
                onEnd = {},
                map = RouteMapActions(onTap = { _, _ -> }, onSelect = {}, onMove = { _, _, _ -> }),
                typing = TypingActions(
                    onTyping = { _, _, _ -> },
                    onHemisphere = { _, _ -> },
                    onApply = {},
                ),
                settings = SettingsActions(
                    onToggle = {},
                    onTyping = { _, _ -> },
                    onApply = {},
                    onSave = {},
                    onRoutes = {},
                    onUpload = {},
                ),
            ),
            map = { _, _ ->
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
            },
        )
    }
}
