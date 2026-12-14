package com.owindev.gcs.core.designsystem.sheet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A modal sheet at the bottom of the screen; back or a tap outside calls [onDismiss]. */
@Composable
fun BottomSheetDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                modifier = Modifier
                    .widthIn(max = SheetMaxWidth)
                    .fillMaxWidth(),
                shape = SheetShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(SheetBorder, MaterialTheme.colorScheme.outline),
            ) {
                content()
            }
        }
    }
}

private val SheetMaxWidth = 640.dp
private val SheetShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
private val SheetBorder = 1.dp
