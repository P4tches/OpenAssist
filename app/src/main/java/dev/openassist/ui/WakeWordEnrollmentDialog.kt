package dev.openassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.openassist.core.wake.WakeWordRecorder
import dev.openassist.core.wake.WakeWordTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WakeWordEnrollmentDialog(
    phrase: String,
    inputDeviceKey: String?,
    onDismiss: () -> Unit,
    onEnrolled: (WakeWordTemplate) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf<WakeWordTemplate?>(null) }
    var message by remember {
        mutableStateOf("Tap record, then say “$phrase” clearly for about 2 seconds.")
    }

    Dialog(onDismissRequest = { if (!recording) onDismiss() }) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Enroll wake phrase", style = MaterialTheme.typography.headlineSmall)
                Text("“$phrase”", style = MaterialTheme.typography.titleMedium)
                Text(message, style = MaterialTheme.typography.bodySmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        enabled = !recording,
                        onClick = onDismiss
                    ) { Text("Cancel") }
                    OutlinedButton(
                        enabled = !recording,
                        onClick = {
                            template = null
                            recording = true
                            message = "Recording… say “$phrase” now."
                            scope.launch {
                                val built = try {
                                    val pcm = withContext(Dispatchers.IO) {
                                        WakeWordRecorder(context, inputDeviceKey).record(2_400)
                                    }
                                    withContext(Dispatchers.Default) {
                                        WakeWordTemplate.fromPcm(pcm)
                                    }
                                } catch (e: Exception) {
                                    message = e.message ?: "Could not record audio"
                                    recording = false
                                    return@launch
                                }
                                recording = false
                                if (built == null) {
                                    message = "Could not detect enough speech. Try again in a quieter place."
                                } else {
                                    template = built
                                    message = "Captured ${built.frameCount} frames. Save to activate the wake word."
                                }
                            }
                        }
                    ) { Text(if (template == null) "Record" else "Record again") }
                    Button(
                        enabled = template != null && !recording,
                        onClick = { template?.let(onEnrolled) }
                    ) { Text("Save") }
                }
            }
        }
    }
}
