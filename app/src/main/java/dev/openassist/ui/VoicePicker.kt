package dev.openassist.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.openassist.voice.TtsVoiceInfo
import java.util.Locale

@Composable
fun VoicePickerDialog(
    voices: List<TtsVoiceInfo>,
    selectedName: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit
) {
    val defaultLocaleTag = remember { Locale.getDefault().toLanguageTag() }
    val sortedVoices = remember(voices, defaultLocaleTag) {
        voices.sortedWith(
            compareByDescending<TtsVoiceInfo> { it.localeTag == defaultLocaleTag }
                .thenByDescending { it.quality }
                .thenBy { it.requiresNetwork }
                .thenBy { it.displayName.ifBlank { it.localeDisplay } }
                .thenBy { it.name }
        )
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 640.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Choose voice", style = MaterialTheme.typography.headlineSmall)
                if (sortedVoices.isEmpty()) {
                    Text("No voices available yet.", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 480.dp)) {
                    item {
                        VoiceRow(
                            title = "System default",
                            subtitle = "Use the engine's default voice",
                            selected = selectedName == null,
                            onClick = { onSelect(null) }
                        )
                    }
                    items(sortedVoices, key = { "${it.name}|${it.localeTag}" }) { voice ->
                        VoiceRow(
                            title = voice.displayName.ifBlank { voice.localeDisplay },
                            subtitle = "${voice.qualityLabel} • ${voice.connectionLabel} • ${voice.name}",
                            selected = selectedName == voice.name,
                            onClick = { onSelect(voice.name) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

@Composable
fun VoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
    ) {
        Text(
            if (selected) "✓ $title" else title,
            style = MaterialTheme.typography.titleSmall
        )
        Text(subtitle, style = MaterialTheme.typography.bodySmall)
    }
}

