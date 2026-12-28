@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.openassist.ui.home

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.WindowManager
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.openassist.GeminiGradient
import dev.openassist.LocalOpenAssistDarkTheme
import dev.openassist.core.display.HomeDisplayPolicy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive


/**
 * Full-screen Home Display UI. Kept separate from the phone assistant UI so future
 * Home Display widgets (timers, recipes, etc.) can be added alongside the response panel.
 */
@Composable
fun HomeDisplayScreen(
    lastResponse: String,
    hasProfiles: Boolean,
    listening: Boolean,
    streaming: Boolean,
    ttsSpeaking: Boolean,
    partialText: String,
    statusText: String?,
    error: String?,
    sessionNotice: String?,
    wakeEnabled: Boolean,
    wakePhrase: String,
    oledMode: Boolean,
    kioskMode: Boolean,
    mainViewResetNonce: Int,
    onStopSpeaking: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity
    val isDarkTheme = LocalOpenAssistDarkTheme.current
    var dimmed by remember { mutableStateOf(HomeDisplayPolicy.shouldStartDimmed()) }
    var interactionNonce by remember { mutableStateOf(0) }
    var wasActive by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var ambientLux by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val value = event?.values?.firstOrNull() ?: return
                ambientLux = value.coerceAtLeast(0f)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sensorManager != null && lightSensor != null) {
            runCatching {
                sensorManager.registerListener(
                    listener,
                    lightSensor,
                    SensorManager.SENSOR_DELAY_NORMAL
                )
            }
        }
        onDispose {
            runCatching { sensorManager?.unregisterListener(listener) }
        }
    }

    val active = listening || streaming || ttsSpeaking || partialText.isNotBlank()

    LaunchedEffect(active) {
        if (active) {
            wasActive = true
            dimmed = false
        } else if (wasActive) {
            wasActive = false
            interactionNonce++
        }
    }

    LaunchedEffect(mainViewResetNonce) {
        if (mainViewResetNonce > 0) {
            wasActive = false
            dimmed = true
        }
    }

    LaunchedEffect(interactionNonce, active) {
        if (HomeDisplayPolicy.shouldScheduleDim(active, interactionNonce)) {
            dimmed = false
            delay(HomeDisplayPolicy.IDLE_DIM_DELAY_MS)
            dimmed = true
        }
    }

    LaunchedEffect(dimmed) {
        if (dimmed) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }

    DisposableEffect(Unit) {
        val window = activity?.window
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, view).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
        }
    }

    DisposableEffect(activity) {
        val act = activity
        if (act != null) {
            // Home Display follows the physical sensor even when system auto-rotate is off.
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
        onDispose {
            if (act != null) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    val targetBrightness = if (dimmed) {
        val raw = ambientLux?.let(HomeDisplayPolicy::dimBrightnessForLux)
            ?: HomeDisplayPolicy.FALLBACK_DIMMED_BRIGHTNESS
        (raw * 100f).toInt() / 100f
    } else {
        WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }
    DisposableEffect(activity, targetBrightness) {
        val window = activity?.window
        if (window != null) {
            val params = window.attributes
            params.screenBrightness = targetBrightness
            window.attributes = params
        }
        onDispose { }
    }

    DisposableEffect(Unit) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            val params = window.attributes
            params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = params
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(kioskMode, lifecycleOwner, activity) {
        val act = activity
        if (kioskMode && act != null) {
            runCatching { act.startLockTask() }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (act != null && kioskMode) {
                when (event) {
                    Lifecycle.Event.ON_RESUME -> runCatching { act.startLockTask() }
                    Lifecycle.Event.ON_PAUSE -> runCatching { act.stopLockTask() }
                    else -> Unit
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (kioskMode && act != null) {
                runCatching { act.stopLockTask() }
            }
        }
    }

    val listenMix by animateFloatAsState(
        targetValue = if (listening) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "homeListenBackground"
    )
    val baseTop = when {
        oledMode -> Color.Black
        isDarkTheme -> Color(0xFF0B0D18)
        else -> Color(0xFFF7F5FF)
    }
    val baseBottom = when {
        oledMode -> Color.Black
        isDarkTheme -> Color(0xFF030305)
        else -> Color(0xFFEEF2FB)
    }
    val listenTop = when {
        oledMode -> Color(0xFF241244)
        isDarkTheme -> Color(0xFF3A2375)
        else -> Color(0xFFE0CEFF)
    }
    val listenBottom = when {
        oledMode -> Color(0xFF0B0618)
        isDarkTheme -> Color(0xFF1A0E3A)
        else -> Color(0xFFF0E2FF)
    }
    val backgroundBrush = Brush.verticalGradient(
        listOf(
            lerp(baseTop, listenTop, listenMix),
            lerp(baseBottom, listenBottom, listenMix)
        )
    )
    val onBackground = when {
        oledMode -> Color(0xFFF4F4F4)
        else -> MaterialTheme.colorScheme.onBackground
    }
    val secondaryText = when {
        oledMode -> Color(0xFF9B9B9B)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val surfaceColor = when {
        oledMode -> Color(0xFF111111)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val accent = when {
        oledMode -> Color(0xFFE6E6E6)
        else -> MaterialTheme.colorScheme.primary
    }
    val errorColor = if (oledMode) Color(0xFFFF8A8A) else MaterialTheme.colorScheme.error

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (dimmed) {
                    dimmed = false
                    interactionNonce++
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) {
            if (dimmed) {
                HomeDisplayClock(
                    now = now,
                    oledMode = oledMode,
                    wakeEnabled = wakeEnabled,
                    wakePhrase = wakePhrase,
                    onBackground = onBackground,
                    secondaryText = secondaryText
                )
            } else {
                HomeDisplayActive(
                    lastResponse = lastResponse,
                    hasProfiles = hasProfiles,
                    streaming = streaming,
                    ttsSpeaking = ttsSpeaking,
                    partialText = partialText,
                    statusText = statusText,
                    error = error,
                    sessionNotice = sessionNotice,
                    wakeEnabled = wakeEnabled,
                    wakePhrase = wakePhrase,
                    onBackground = onBackground,
                    secondaryText = secondaryText,
                    surfaceColor = surfaceColor,
                    accent = accent,
                    errorColor = errorColor,
                    onStopSpeaking = onStopSpeaking
                )
            }

            HomeDisplayBranding(
                oledMode = oledMode,
                dimmed = dimmed,
                onBackground = onBackground,
                secondaryText = secondaryText,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
            )

            IconButton(
                onClick = {
                    if (dimmed) {
                        dimmed = false
                        interactionNonce++
                    }
                    runCatching { activity?.stopLockTask() }
                    onOpenSettings()
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = "Settings",
                    tint = secondaryText.copy(alpha = if (dimmed) 0.35f else 0.8f)
                )
            }
        }
    }
}

@Composable
private fun HomeDisplayBranding(
    oledMode: Boolean,
    dimmed: Boolean,
    onBackground: Color,
    secondaryText: Color,
    modifier: Modifier = Modifier
) {
    val alpha = if (dimmed) 0.68f else 0.85f
    val markShape = MaterialShapes.Cookie9Sided.toShape()
    Row(
        modifier = modifier.alpha(alpha),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (oledMode) {
            Icon(
                Icons.Filled.AutoAwesome,
                contentDescription = null,
                tint = onBackground,
                modifier = Modifier.size(20.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(markShape)
                    .background(GeminiGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Text(
            "OpenAssist",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = secondaryText
        )
    }
}

@Composable
private fun HomeDisplayActive(
    lastResponse: String,
    hasProfiles: Boolean,
    streaming: Boolean,
    ttsSpeaking: Boolean,
    partialText: String,
    statusText: String?,
    error: String?,
    sessionNotice: String?,
    wakeEnabled: Boolean,
    wakePhrase: String,
    onBackground: Color,
    secondaryText: Color,
    surfaceColor: Color,
    accent: Color,
    errorColor: Color,
    onStopSpeaking: () -> Unit
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val minScrollSpeedPx = with(density) { 10.dp.toPx() }
    val maxScrollSpeedPx = with(density) { 48.dp.toPx() }
    val isDraggedState = scrollState.interactionSource.collectIsDraggedAsState()
    val currentResponseText by rememberUpdatedState(lastResponse)
    var speechStartNanos by remember { mutableStateOf(0L) }

    LaunchedEffect(streaming) {
        if (streaming) {
            speechStartNanos = 0L
            scrollState.scrollTo(0)
        }
    }
    LaunchedEffect(lastResponse.isBlank()) {
        if (lastResponse.isBlank()) {
            speechStartNanos = 0L
            scrollState.scrollTo(0)
        }
    }
    LaunchedEffect(ttsSpeaking) {
        if (!ttsSpeaking) return@LaunchedEffect
        val start = withFrameNanos { it }
        if (speechStartNanos == 0L) speechStartNanos = start
        var lastApplied = scrollState.value
        var lastUpdate = 0L
        var pauseUntil = 0L
        while (isActive) {
            val now = withFrameNanos { it }
            val current = scrollState.value
            val max = scrollState.maxValue
            val userInteracting = isDraggedState.value || abs(current - lastApplied) > 1
            if (userInteracting) {
                // Let the user take over freely; resume slowly after they stop.
                speechStartNanos = now
                pauseUntil = now + 1_500_000_000L
                lastApplied = current
                continue
            }
            if (now < pauseUntil || current >= max) {
                lastApplied = current
                continue
            }
            if (lastUpdate != 0L && now - lastUpdate < 32_000_000L) {
                continue
            }
            val dtSec = if (lastUpdate == 0L) {
                0.016f
            } else {
                ((now - lastUpdate) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
            }
            lastUpdate = now
            val elapsedSec =
                ((now - speechStartNanos) / 1_000_000_000f).coerceAtLeast(0f)
            val totalSec =
                HomeDisplayPolicy.estimateSpeechDurationMs(currentResponseText) / 1000f
            val remainingSec = (totalSec - elapsedSec).coerceAtLeast(0.5f)
            val remainingPx = (max - current).toFloat()
            val speedPx = (remainingPx / remainingSec)
                .coerceIn(minScrollSpeedPx, maxScrollSpeedPx)
            val target = (current + speedPx * dtSec).roundToInt()
                .coerceIn(current, max)
            if (target > current) {
                scrollState.scrollTo(target)
            }
            lastApplied = scrollState.value
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 44.dp)
    ) {
        val landscape = maxWidth > maxHeight
        val screenWidth = maxWidth
        val horizontalPadding = if (landscape) 56.dp else 24.dp
        val verticalPadding = if (landscape) 12.dp else 20.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (landscape) 10.dp else 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                when {
                    !hasProfiles -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Set up OpenAssist",
                                fontSize = if (landscape) 34.sp else 30.sp,
                                fontWeight = FontWeight.Medium,
                                color = onBackground,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                "Add a provider profile in Settings to get started.",
                                fontSize = 18.sp,
                                color = secondaryText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    lastResponse.isBlank() && streaming -> {
                        LoadingIndicator(
                            modifier = Modifier.size(52.dp),
                            color = accent
                        )
                    }
                    lastResponse.isBlank() -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Ask me anything",
                                fontSize = if (landscape) 44.sp else 36.sp,
                                fontWeight = FontWeight.Medium,
                                color = onBackground,
                                textAlign = TextAlign.Center
                            )
                            if (wakeEnabled) {
                                Text(
                                    "Say “$wakePhrase”",
                                    fontSize = if (landscape) 22.sp else 18.sp,
                                    color = secondaryText,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                    else -> {
                        val maxFont = when {
                            landscape -> 42f
                            screenWidth >= 600.dp -> 42f
                            else -> 34f
                        }
                        val length = lastResponse.length
                        val fontSize = when {
                            length <= 80 -> maxFont
                            length <= 200 -> maxFont * 0.82f
                            length <= 400 -> maxFont * 0.68f
                            else -> maxFont * 0.55f
                        }.coerceAtLeast(18f)
                        val textAlign = if (length <= 260) TextAlign.Center else TextAlign.Start
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState)
                                .padding(vertical = 8.dp),
                            horizontalAlignment = if (textAlign == TextAlign.Center) {
                                Alignment.CenterHorizontally
                            } else {
                                Alignment.Start
                            }
                        ) {
                            Text(
                                text = lastResponse,
                                modifier = Modifier.fillMaxWidth(),
                                fontSize = fontSize.sp,
                                lineHeight = (fontSize * 1.25f).sp,
                                fontWeight = FontWeight.Medium,
                                color = onBackground,
                                textAlign = textAlign
                            )
                        }
                    }
                }
            }

            if (partialText.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = surfaceColor
                ) {
                    Text(
                        "“$partialText”",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        fontSize = if (landscape) 16.sp else 18.sp,
                        color = secondaryText,
                        maxLines = 3
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                error?.let {
                    Text(
                        it,
                        color = errorColor,
                        fontSize = 16.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 3
                    )
                }
                if (statusText != null) {
                    Row(
                        modifier = Modifier
                            .background(surfaceColor, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        HomeStatusDot(color = accent)
                        Text(
                            statusText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = accent
                        )
                    }
                } else if (error == null && sessionNotice != null) {
                    Text(
                        sessionNotice,
                        color = secondaryText,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                } else if (error == null && lastResponse.isNotBlank() && !ttsSpeaking) {
                    if (wakeEnabled) {
                        Text(
                            "Say “$wakePhrase”",
                            color = secondaryText.copy(alpha = 0.75f),
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                if (ttsSpeaking) {
                    TextButton(onClick = onStopSpeaking) {
                        Icon(
                            Icons.Filled.VolumeOff,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Stop speaking")
                    }
                }
            }

        }
    }
}

@Composable
private fun HomeDisplayClock(
    now: Long,
    oledMode: Boolean,
    wakeEnabled: Boolean,
    wakePhrase: String,
    onBackground: Color,
    secondaryText: Color
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
    ) {
        val landscape = maxWidth > maxHeight
        val timeFormat = remember { SimpleDateFormat("h:mm", Locale.getDefault()) }
        val dateFormat = remember { SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()) }
        val timeSize = when {
            landscape -> 108f
            maxWidth >= 600.dp -> 96f
            else -> 78f
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    timeFormat.format(Date(now)),
                    fontSize = timeSize.sp,
                    lineHeight = timeSize.sp,
                    fontWeight = FontWeight.Light,
                    color = if (oledMode) Color(0xFFEDEDED) else onBackground
                )
                Text(
                    dateFormat.format(Date(now)),
                    fontSize = if (landscape) 24.sp else 20.sp,
                    color = secondaryText
                )
                if (wakeEnabled) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Say “$wakePhrase”",
                        fontSize = 15.sp,
                        color = secondaryText.copy(alpha = 0.82f)
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeStatusDot(color: Color) {
    val transition = rememberInfiniteTransition(label = "homeStatus")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "homeStatusAlpha"
    )
    Box(
        modifier = Modifier
            .size(8.dp)
            .alpha(alpha)
            .background(color, RoundedCornerShape(50))
    )
}
