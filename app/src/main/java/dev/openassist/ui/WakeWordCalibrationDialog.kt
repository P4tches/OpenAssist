@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.openassist.core.wake.WakeWordRecorder
import dev.openassist.core.wake.WakeWordTuning
import dev.openassist.wake.WakeWordCalibrationResult
import dev.openassist.wake.WakeWordCalibrator
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CalibrationPhase { Idle, Countdown, Recording, Checking, Analyzing, Review, Error }

private enum class CalibrationErrorKind { Recording, Analysis }

@Composable
fun WakeWordCalibrationDialog(
    phrase: String,
    inputDeviceKey: String?,
    stepLabel: String? = null,
    onDismiss: () -> Unit,
    onApply: (Float, WakeWordCalibrationResult) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(CalibrationPhase.Idle) }
    var countdown by remember { mutableIntStateOf(0) }
    var checkingAttempt by remember { mutableIntStateOf(1) }
    var attempts by remember { mutableStateOf<List<ShortArray>>(emptyList()) }
    var activeSlot by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<WakeWordCalibrationResult?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorKind by remember { mutableStateOf(CalibrationErrorKind.Recording) }
    var failedSlot by remember { mutableStateOf<Int?>(null) }
    val levelFlow = remember { MutableStateFlow(0f) }
    val speechFlow = remember { MutableStateFlow(false) }
    val liveLevel by levelFlow.collectAsState()
    val heardSpeech by speechFlow.collectAsState()

    val busy = phase == CalibrationPhase.Countdown ||
        phase == CalibrationPhase.Recording ||
        phase == CalibrationPhase.Checking ||
        phase == CalibrationPhase.Analyzing

    fun runAnalysis() {
        if (attempts.isEmpty() || phase == CalibrationPhase.Analyzing) return
        result = null
        errorMessage = null
        phase = CalibrationPhase.Analyzing
        scope.launch {
            try {
                val calibration = withContext(Dispatchers.Default) {
                    WakeWordCalibrator.calibrate(context, phrase, attempts)
                }
                result = calibration
                phase = CalibrationPhase.Review
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorKind = CalibrationErrorKind.Analysis
                errorMessage = e.message ?: "Could not analyze your recordings"
                phase = CalibrationPhase.Error
            }
        }
    }

    suspend fun performAttempt(slot: Int?) {
        val reanalyzeSameCount = slot != null && result != null
        activeSlot = slot
        errorMessage = null
        phase = CalibrationPhase.Countdown
        for (n in 3 downTo 1) {
            countdown = n
            delay(850)
        }
        countdown = 0
        phase = CalibrationPhase.Recording
        levelFlow.value = 0f
        speechFlow.value = false
        val recording = try {
            withContext(Dispatchers.IO) {
                WakeWordRecorder(context, inputDeviceKey).recordGuided(
                    onLevel = { levelFlow.value = it },
                    onSpeechChanged = { speechFlow.value = it }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            levelFlow.value = 0f
            speechFlow.value = false
            failedSlot = slot
            errorKind = CalibrationErrorKind.Recording
            errorMessage = e.message ?: "Could not access the microphone"
            phase = CalibrationPhase.Error
            return
        }
        levelFlow.value = 0f
        speechFlow.value = false
        if (!recording.speechDetected || recording.pcm.size < 4_000) {
            failedSlot = slot
            errorKind = CalibrationErrorKind.Recording
            errorMessage = "I didn't hear “$phrase”. Try that attempt again."
            phase = CalibrationPhase.Error
            return
        }
        checkingAttempt = (slot ?: attempts.size) + 1
        phase = CalibrationPhase.Checking
        val accepted = try {
            withContext(Dispatchers.Default) {
                WakeWordCalibrator.detectsAttempt(context, phrase, recording.pcm)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failedSlot = slot
            errorKind = CalibrationErrorKind.Recording
            errorMessage = e.message ?: "Could not check that attempt"
            phase = CalibrationPhase.Error
            return
        }
        if (!accepted) {
            failedSlot = slot
            errorKind = CalibrationErrorKind.Recording
            errorMessage = "Attempt $checkingAttempt wasn't recognized as “$phrase”. Try that attempt again."
            phase = CalibrationPhase.Error
            return
        }
        val updated = if (slot == null) {
            attempts + recording.pcm
        } else {
            attempts.toMutableList().also { list ->
                if (slot in list.indices) list[slot] = recording.pcm else list.add(recording.pcm)
            }
        }
        attempts = updated
        result = null
        if (reanalyzeSameCount || updated.size >= WakeWordTuning.TARGET_CALIBRATION_ATTEMPTS) {
            runAnalysis()
        } else {
            activeSlot = null
            phase = CalibrationPhase.Countdown
            countdown = 0
            delay(650)
            performAttempt(null)
        }
    }

    fun startAttempt(slot: Int?) {
        if (busy) return
        failedSlot = slot
        countdown = 3
        phase = CalibrationPhase.Countdown
        activeSlot = slot
        scope.launch { performAttempt(slot) }
    }

    fun startOver() {
        if (busy) return
        attempts = emptyList()
        result = null
        activeSlot = null
        errorMessage = null
        startAttempt(null)
    }

    val review = result
    val message = when (phase) {
        CalibrationPhase.Idle ->
            "Tap Start, then say “$phrase” three times. We'll count down, record, and check each attempt before moving to the next. You can redo any attempt later."
        CalibrationPhase.Countdown -> when {
            countdown > 0 -> "Attempt ${(activeSlot ?: attempts.size) + 1} — get ready…"
            attempts.isEmpty() -> "Get ready…"
            else -> "Attempt ${attempts.size} accepted ✓. Get ready for attempt ${attempts.size + 1}…"
        }
        CalibrationPhase.Recording ->
            if (heardSpeech) "Hearing you — finish saying “$phrase”."
            else "Say “$phrase” now."
        CalibrationPhase.Checking -> "Checking attempt $checkingAttempt…"
        CalibrationPhase.Analyzing -> "Finding the best sensitivity for your recordings…"
        CalibrationPhase.Review -> if (review != null) {
            val percent = (review.sensitivity * 100).roundToInt()
            if (review.detectedAll) {
                "All ${review.attempts} recordings matched. Recommended sensitivity: $percent%."
            } else {
                "Matched ${review.detections} of ${review.attempts} recordings. Redo a missed attempt, or use $percent%."
            }
        } else {
            ""
        }
        CalibrationPhase.Error -> errorMessage ?: "Something went wrong. Try again."
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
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
                Text("Calibrate wake phrase", style = MaterialTheme.typography.headlineSmall)
                if (!stepLabel.isNullOrBlank()) {
                    Text(
                        stepLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text("“$phrase”", style = MaterialTheme.typography.titleMedium)
                if (phase == CalibrationPhase.Countdown && countdown > 0) {
                    Text(
                        countdown.toString(),
                        style = MaterialTheme.typography.displayLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (phase == CalibrationPhase.Recording) {
                    Text(
                        if (heardSpeech) "Hearing you…" else "Say it now",
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LinearProgressIndicator(
                        progress = { liveLevel },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (phase == CalibrationPhase.Checking || phase == CalibrationPhase.Analyzing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(message, style = MaterialTheme.typography.bodySmall)

                if (attempts.isNotEmpty()) {
                    Text(
                        "Recordings",
                        style = MaterialTheme.typography.titleSmall
                    )
                    attempts.forEachIndexed { index, _ ->
                        val matched = if (phase == CalibrationPhase.Review && review != null) {
                            review.attemptDetections.getOrNull(index)
                        } else {
                            null
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Attempt ${index + 1}",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                when {
                                    matched == true -> "✓ matched"
                                    matched == false -> "✗ not matched"
                                    activeSlot == index && phase in setOf(
                                        CalibrationPhase.Countdown,
                                        CalibrationPhase.Recording,
                                        CalibrationPhase.Checking
                                    ) -> "retrying…"
                                    else -> "✓ accepted"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    matched == false -> MaterialTheme.colorScheme.error
                                    matched == true -> MaterialTheme.colorScheme.primary
                                    activeSlot == index && phase != CalibrationPhase.Review &&
                                        phase != CalibrationPhase.Error ->
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.primary
                                }
                            )
                            if (!busy) {
                                TextButton(onClick = { startAttempt(index) }) {
                                    Text("Redo")
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when (phase) {
                        CalibrationPhase.Idle, CalibrationPhase.Countdown,
                        CalibrationPhase.Recording, CalibrationPhase.Checking,
                        CalibrationPhase.Analyzing -> {
                            Row(horizontalArrangement = Arrangement.End) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = onDismiss
                                ) { Text("Cancel") }
                                if (phase == CalibrationPhase.Idle) {
                                    Button(onClick = { startAttempt(null) }) { Text("Start") }
                                }
                            }
                        }
                        CalibrationPhase.Error -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (errorKind == CalibrationErrorKind.Recording && review != null) {
                                    OutlinedButton(
                                        onClick = {
                                            errorMessage = null
                                            phase = CalibrationPhase.Review
                                        }
                                    ) { Text("Keep previous") }
                                } else if (errorKind == CalibrationErrorKind.Recording &&
                                    attempts.size >= WakeWordTuning.MIN_CALIBRATION_ATTEMPTS
                                ) {
                                    OutlinedButton(onClick = { runAnalysis() }) {
                                        Text("Use ${attempts.size} recordings")
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = onDismiss) { Text("Cancel") }
                                OutlinedButton(
                                    onClick = {
                                        if (errorKind == CalibrationErrorKind.Recording) {
                                            startAttempt(failedSlot)
                                        } else {
                                            runAnalysis()
                                        }
                                    }
                                ) {
                                    Text(if (errorKind == CalibrationErrorKind.Recording) "Try again" else "Check again")
                                }
                            }
                        }
                        CalibrationPhase.Review -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = onDismiss) { Text("Cancel") }
                                OutlinedButton(onClick = { startOver() }) { Text("Start over") }
                                Button(
                                    enabled = review != null,
                                    onClick = {
                                        review?.let { onApply(it.sensitivity, it) }
                                    }
                                ) {
                                    val percent = review?.let { (it.sensitivity * 100).roundToInt() }
                                    Text(if (percent != null) "Use $percent%" else "Use")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
