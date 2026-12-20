package com.owindev.gcs.feature.hud

import android.Manifest.permission.ACCESS_LOCAL_NETWORK
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The way to allow the local network (#232): returns what the "Allow" button does, and shows the explanation before
 * the system's dialog while [denied]. The permission is read again on every resume, as the operator may allow it in
 * the app's settings.
 */
// Only reached on Android 17 and later: the link is denied nowhere else.
@SuppressLint("InlinedApi")
@Composable
internal fun rememberLocalNetworkRequest(denied: Boolean, viewModel: LocalNetworkViewModel): () -> Unit {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.onAnswered()
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onAnswered()
        onPauseOrDispose {}
    }
    val onAllow = {
        val canAskAgain = activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, ACCESS_LOCAL_NETWORK)
        when (viewModel.onAllow(canAskAgain)) {
            LocalNetworkAction.REQUEST -> launcher.launch(ACCESS_LOCAL_NETWORK)

            LocalNetworkAction.OPEN_SETTINGS -> context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        }
    }
    val explains by viewModel.explains.collectAsStateWithLifecycle()
    if (denied && explains) {
        AlertDialog(
            onDismissRequest = viewModel::onNotNow,
            title = { Text(text = stringResource(id = R.string.hud_local_network_explain_title)) },
            text = { Text(text = stringResource(id = R.string.hud_local_network_explain)) },
            confirmButton = {
                TextButton(onClick = onAllow) { Text(text = stringResource(id = R.string.hud_local_network_continue)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onNotNow) {
                    Text(text = stringResource(id = R.string.hud_local_network_not_now))
                }
            },
        )
    }
    return onAllow
}
