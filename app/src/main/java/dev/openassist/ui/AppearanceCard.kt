@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.openassist.core.data.SettingsRepository

@Composable
fun AppearanceCard(
    themeMode: String,
    dynamicColor: Boolean,
    onSelect: (String) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium)
            Text(
                "Auto follows your system light/dark setting. Dynamic color uses your wallpaper palette on Android 12+.",
                style = MaterialTheme.typography.bodySmall
            )
            ButtonGroup(
                overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                modifier = Modifier.fillMaxWidth()
            ) {
                toggleableItem(
                    checked = themeMode == SettingsRepository.THEME_MODE_LIGHT,
                    label = "Light",
                    onCheckedChange = { checked ->
                        if (checked) onSelect(SettingsRepository.THEME_MODE_LIGHT)
                    },
                    weight = 1f
                )
                toggleableItem(
                    checked = themeMode == SettingsRepository.THEME_MODE_DARK,
                    label = "Dark",
                    onCheckedChange = { checked ->
                        if (checked) onSelect(SettingsRepository.THEME_MODE_DARK)
                    },
                    weight = 1f
                )
                toggleableItem(
                    checked = themeMode == SettingsRepository.THEME_MODE_AUTO,
                    label = "Auto",
                    onCheckedChange = { checked ->
                        if (checked) onSelect(SettingsRepository.THEME_MODE_AUTO)
                    },
                    weight = 1f
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dynamic color", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Use Material You wallpaper colors where available.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ResetSettingButton("Dynamic color", "On") {
                        onDynamicColorChange(true)
                    }
                    Switch(
                        checked = dynamicColor,
                        onCheckedChange = onDynamicColorChange
                    )
                }
            }
        }
    }
}
