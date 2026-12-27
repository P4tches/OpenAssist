package dev.openassist.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * Small circular restore button that resets one setting to its app default.
 * Always asks for confirmation before resetting.
 */
@Composable
fun ResetSettingButton(
    settingName: String,
    defaultSummary: String,
    modifier: Modifier = Modifier,
    onReset: () -> Unit
) {
    var confirming by remember { mutableStateOf(false) }
    FilledTonalIconButton(
        onClick = { confirming = true },
        modifier = modifier
    ) {
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = "Reset $settingName to default"
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Reset $settingName?") },
            text = { Text("This will restore the default: $defaultSummary.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onReset()
                    }
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Cancel") }
            }
        )
    }
}
