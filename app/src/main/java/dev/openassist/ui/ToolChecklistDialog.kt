package dev.openassist.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.openassist.core.mcp.McpTool

@Composable
fun ToolChecklistDialog(
    title: String,
    tools: List<McpTool>,
    existingDisabled: Set<String>,
    loading: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit
) {
    var disabled by remember { mutableStateOf(existingDisabled) }
    val toolNames = remember(tools) { tools.map { it.name }.toSet() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Select the tools this server should offer to the model. Disabled tools stay on the server but are hidden from chat.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (loading) {
                    Text("Loading tools…", style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (onRetry != null) {
                        OutlinedButton(onClick = onRetry) { Text("Retry") }
                    }
                }
                if (!loading && error == null && tools.isEmpty()) {
                    Text("This server advertises no tools.", style = MaterialTheme.typography.bodySmall)
                }
                if (tools.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { disabled = ToolSelection.allEnabled() }) { Text("Select all") }
                        TextButton(onClick = { disabled = ToolSelection.allDisabled(toolNames) }) { Text("Clear all") }
                    }
                    Column(
                        modifier = Modifier
                            .heightIn(max = 440.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        tools.forEach { tool ->
                            val enabled = tool.name !in disabled
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        disabled = ToolSelection.setEnabled(
                                            disabled,
                                            tool.name,
                                            !enabled
                                        )
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tool.name, style = MaterialTheme.typography.titleSmall)
                                    val details = listOfNotNull(
                                        tool.title?.takeIf { it.isNotBlank() },
                                        tool.description.takeIf { it.isNotBlank() }
                                    ).joinToString(" — ")
                                    if (details.isNotBlank()) {
                                        Text(details, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { checked ->
                                        disabled = ToolSelection.setEnabled(
                                            disabled,
                                            tool.name,
                                            checked
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(
                        enabled = !loading && error == null,
                        onClick = {
                            onSave(ToolSelection.filteredForSave(disabled, toolNames))
                        }
                    ) { Text("Save") }
                }
            }
        }
    }
}
