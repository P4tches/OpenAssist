@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.openassist.core.data.SettingsRepository

@Composable
fun InterfaceCard(
    setupMode: String?,
    homeDisplayOled: Boolean,
    homeDisplayKiosk: Boolean,
    onSelectMode: (String) -> Unit,
    onSetHomeDisplayOled: (Boolean) -> Unit,
    onSetHomeDisplayKiosk: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentMode = if (setupMode == SettingsRepository.SETUP_MODE_HOME) {
        SettingsRepository.SETUP_MODE_HOME
    } else {
        SettingsRepository.SETUP_MODE_PHONE
    }
    var pendingMode by remember { mutableStateOf<String?>(null) }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Interface", style = MaterialTheme.typography.titleMedium)
            Text(
                "Choose the assistant UI for this device. Changing it restarts OpenAssist.",
                style = MaterialTheme.typography.bodySmall
            )
            ButtonGroup(
                overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                modifier = Modifier.fillMaxWidth()
            ) {
                toggleableItem(
                    checked = currentMode == SettingsRepository.SETUP_MODE_PHONE,
                    label = "Phone Assistant",
                    onCheckedChange = { checked ->
                        if (checked && currentMode != SettingsRepository.SETUP_MODE_PHONE) {
                            pendingMode = SettingsRepository.SETUP_MODE_PHONE
                        }
                    },
                    weight = 1f
                )
                toggleableItem(
                    checked = currentMode == SettingsRepository.SETUP_MODE_HOME,
                    label = "Home Display",
                    onCheckedChange = { checked ->
                        if (checked && currentMode != SettingsRepository.SETUP_MODE_HOME) {
                            pendingMode = SettingsRepository.SETUP_MODE_HOME
                        }
                    },
                    weight = 1f
                )
            }
            Text(
                when (currentMode) {
                    SettingsRepository.SETUP_MODE_HOME ->
                        "Shows the last reply in large text, adapts to portrait and landscape, and dims to a clock after a minute of inactivity."
                    else ->
                        "Standard phone assistant layout with chat history, typing, and voice controls."
                },
                style = MaterialTheme.typography.bodySmall
            )

            if (currentMode == SettingsRepository.SETUP_MODE_HOME) {
                Spacer(Modifier.height(4.dp))
                Text("Home Display options", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("OLED optimized", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Pure black background with high-contrast, minimal text.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ResetSettingButton("OLED optimized", "Off") {
                            onSetHomeDisplayOled(false)
                        }
                        Switch(
                            checked = homeDisplayOled,
                            onCheckedChange = onSetHomeDisplayOled
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Kiosk mode", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Hides system bars and asks Android to pin OpenAssist to the screen. Use the settings button to leave.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ResetSettingButton("Kiosk mode", "Off") {
                            onSetHomeDisplayKiosk(false)
                        }
                        Switch(
                            checked = homeDisplayKiosk,
                            onCheckedChange = onSetHomeDisplayKiosk
                        )
                    }
                }
            }
        }
    }

    pendingMode?.let { target ->
        val targetLabel = if (target == SettingsRepository.SETUP_MODE_HOME) {
            "Home Display"
        } else {
            "Phone Assistant"
        }
        AlertDialog(
            onDismissRequest = { pendingMode = null },
            title = { Text("Switch to $targetLabel?") },
            text = {
                Text(
                    "OpenAssist needs to restart to apply the new interface. Your settings and conversations are kept."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingMode = null
                        onSelectMode(target)
                    }
                ) { Text("Restart") }
            },
            dismissButton = {
                TextButton(onClick = { pendingMode = null }) { Text("Cancel") }
            }
        )
    }
}

