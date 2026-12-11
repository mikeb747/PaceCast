package com.pacecast.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pacecast.app.ble.BleRscServer
import com.pacecast.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val KMH_TO_MPH = 0.621371192f
private const val MPH_TO_KMH = 1.609344f

private fun kmhToMph(kmh: Float): Float = kmh * KMH_TO_MPH
private fun mphToKmh(mph: Float): Float = mph * MPH_TO_KMH
private fun roundToTenth(v: Float): Float = (v * 10f).roundToInt() / 10f
private fun getDisplayPresetSpeed(presetKmh: Float, unitSystem: String): Float {
    return if (unitSystem == "imperial") roundToTenth(kmhToMph(presetKmh)) else roundToTenth(presetKmh)
}

private fun formatPaceKm(speedKmh: Float): String {
    if (speedKmh <= 0f) return "--:--"
    val totalSecs = (3600f / speedKmh).roundToInt()
    val mins = totalSecs / 60
    val secs = totalSecs % 60
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

private fun formatPaceMile(speedKmh: Float): String {
    if (speedKmh <= 0f) return "--:--"
    val speedMph = kmhToMph(speedKmh)
    if (speedMph <= 0f) return "--:--"
    val totalSecs = (3600f / speedMph).roundToInt()
    val mins = totalSecs / 60
    val secs = totalSecs % 60
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

@Composable
fun PaceCastScreen(
    bleServer: BleRscServer,
    onToggleAdvertising: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { context.getSharedPreferences("pacecast_prefs", Context.MODE_PRIVATE) }

    var isAccessibilityOverlayEnabled by remember {
        mutableStateOf(com.pacecast.app.ble.PaceCastIslandAccessibilityService.isServiceEnabled(context))
    }
    var isDynamicIslandBannerDismissed by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityOverlayEnabled =
                    com.pacecast.app.ble.PaceCastIslandAccessibilityService.isServiceEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isAdvertising by bleServer.isAdvertising.collectAsState()
    val deviceCount by bleServer.subscribedDeviceCount.collectAsState()
    val activePhoneLinkWatchName by com.pacecast.app.ble.SpeedStateManager.activePhoneLinkWatchName.collectAsState()

    val currentSpeed by com.pacecast.app.ble.SpeedStateManager.currentSpeed.collectAsState()
    val previousSpeed by com.pacecast.app.ble.SpeedStateManager.previousSpeed.collectAsState()
    var keypadBuffer by remember { mutableStateOf("") }

    // Confirmation dialog state for turning off broadcasting
    var showStopBroadcastingDialog by remember { mutableStateOf(false) }

    // Unit System state: "metric" (km/h & /km) vs "imperial" (mph & /mi)
    val unitSystem by com.pacecast.app.ble.SpeedStateManager.unitSystem.collectAsState()

    fun toggleUnitSystem() {
        val next = if (unitSystem == "metric") "imperial" else "metric"
        com.pacecast.app.ble.SpeedStateManager.setUnitSystem(next, context)
    }

    // Dynamic Presets (saved to SharedPreferences so they persist across app restarts)
    val defaultPresets = listOf(6.0f, 11.0f, 11.5f, 12.0f, 16.0f, 17.0f)
    var presets by remember {
        mutableStateOf(
            run {
                val saved = prefs.getString("presets_csv", null)
                if (saved != null && saved != "5.0,8.0,10.0,12.0,15.0,16.8") {
                    val list = saved.split(",").mapNotNull { it.toFloatOrNull() }
                    if (list.size == 6) list else defaultPresets
                } else {
                    defaultPresets
                }
            }
        )
    }

    var editingPresetIndex by remember { mutableStateOf<Int?>(null) }
    var presetEditBuffer by remember { mutableStateOf("") }

    // 3-second debounce state management
    var isAdjustmentBurstActive by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    var debounceJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun applyAdjustment(delta: Float) {
        if (!isAdjustmentBurstActive) {
            com.pacecast.app.ble.SpeedStateManager.setPreviousSpeedDirectly(currentSpeed, context)
            isAdjustmentBurstActive = true
        }

        debounceJob?.cancel()
        debounceJob = coroutineScope.launch {
            delay(3000L)
            isAdjustmentBurstActive = false
        }

        val next = if (unitSystem == "imperial") {
            val currentMph = roundToTenth(kmhToMph(currentSpeed))
            val targetMph = roundToTenth(currentMph + delta).coerceAtLeast(0.0f)
            roundToTenth(mphToKmh(targetMph))
        } else {
            roundToTenth(currentSpeed + delta)
        }
        com.pacecast.app.ble.SpeedStateManager.updateSpeedDirectly(next.coerceIn(0.0f, 30.0f), context)
    }

    fun swapPaces() {
        debounceJob?.cancel()
        isAdjustmentBurstActive = false
        com.pacecast.app.ble.SpeedStateManager.swapPaces(context)
    }

    fun selectPreset(preset: Float) {
        debounceJob?.cancel()
        isAdjustmentBurstActive = false

        com.pacecast.app.ble.SpeedStateManager.setSpeed(preset.coerceIn(0.0f, 30.0f), context)
        keypadBuffer = ""
    }

    fun openPresetEditor(index: Int) {
        editingPresetIndex = index
        val displayVal = getDisplayPresetSpeed(presets[index], unitSystem)
        presetEditBuffer = String.format(Locale.US, "%.1f", displayVal)
    }

    fun savePresetEdit() {
        val index = editingPresetIndex ?: return
        val parsed = presetEditBuffer.toFloatOrNull() ?: return
        val clampedKmh = if (unitSystem == "imperial") {
            val existingKmh = presets[index]
            val existingMph = getDisplayPresetSpeed(existingKmh, "imperial")
            if (Math.abs(existingMph - roundToTenth(parsed)) < 0.001f) {
                existingKmh
            } else {
                roundToTenth(mphToKmh(roundToTenth(parsed))).coerceIn(0.0f, 24.0f)
            }
        } else {
            roundToTenth(parsed).coerceIn(0.0f, 24.0f)
        }
        val updated = presets.toMutableList()
        updated[index] = clampedKmh
        presets = updated
        prefs.edit().putString("presets_csv", updated.joinToString(",")).apply()
        editingPresetIndex = null
        presetEditBuffer = ""
    }

    fun handlePresetKeypad(key: String) {
        if (key == "DEL") {
            if (presetEditBuffer.isNotEmpty()) {
                presetEditBuffer = presetEditBuffer.dropLast(1)
            }
            return
        }

        if (key == "." && presetEditBuffer.contains(".")) return
        if (presetEditBuffer.contains(".") && presetEditBuffer.substringAfter(".").length >= 1) return

        val maxPresetInUnit = if (unitSystem == "metric") 24.0f else roundToTenth(kmhToMph(24.0f))
        val candidate = if (presetEditBuffer == "0" && key != ".") key else presetEditBuffer + key
        val num = candidate.toFloatOrNull()
        if (num != null && num > maxPresetInUnit) return
        if (candidate.length <= 4) {
            presetEditBuffer = candidate
        }
    }

    fun submitKeypadPace() {
        debounceJob?.cancel()
        isAdjustmentBurstActive = false

        val parsed = keypadBuffer.toFloatOrNull()
        if (parsed != null) {
            val speedKmh = if (unitSystem == "metric") parsed else mphToKmh(parsed)
            val clamped = roundToTenth(speedKmh).coerceIn(0.0f, 30.0f)
            com.pacecast.app.ble.SpeedStateManager.setSpeed(clamped, context)
        }
        keypadBuffer = ""
    }

    fun handleKeyPress(key: String) {
        if (key == "DEL") {
            if (keypadBuffer.isNotEmpty()) {
                keypadBuffer = keypadBuffer.dropLast(1)
            }
            return
        }

        if (key == "." && keypadBuffer.contains(".")) return
        if (keypadBuffer.contains(".") && keypadBuffer.substringAfter(".").length >= 1) return

        val maxSpeedInUnit = if (unitSystem == "metric") 30.0f else roundToTenth(kmhToMph(30.0f))
        val candidate = if (keypadBuffer == "0" && key != ".") key else keypadBuffer + key
        val num = candidate.toFloatOrNull()
        if (num != null && num > maxSpeedInUnit) return
        if (candidate.length <= 4) {
            keypadBuffer = candidate
        }
    }

    // Pure black full-screen background with bottom gesture navigation bar inset
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .navigationBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Header with status pill (confirmation dialog on turn-off)
            HeaderSection(
                isAdvertising = isAdvertising,
                deviceCount = deviceCount,
                onToggle = {
                    if (isAdvertising) {
                        showStopBroadcastingDialog = true
                    } else {
                        onToggleAdvertising()
                    }
                }
            )

            // Prompt to enable Dynamic Island Accessibility Service (swipe away to dismiss until next app launch)
            AnimatedVisibility(
                visible = isAdvertising && !isAccessibilityOverlayEnabled && !isDynamicIslandBannerDismissed,
                exit = shrinkVertically(animationSpec = tween(durationMillis = 200)) +
                    fadeOut(animationSpec = tween(durationMillis = 150))
            ) {
                DynamicIslandPermissionBanner(
                    onRequestPermission = {
                        try {
                            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {}
                    },
                    onDismiss = {
                        isDynamicIslandBannerDismissed = true
                    }
                )
            }

            // Warning banner if Garmin/Watch phone link is active and foot pod is not connected yet
            if (isAdvertising && deviceCount == 0 && activePhoneLinkWatchName != null) {
                GarminPhoneLinkWarningBanner(watchName = activePhoneLinkWatchName ?: "Garmin Watch")
            }

            // Current Pace Card: Compacted height, inline labels, flush +/- buttons
            CurrentPaceCard(
                speedKmh = currentSpeed,
                unitSystem = unitSystem,
                onToggleUnit = { toggleUnitSystem() },
                onAdjust = { delta -> applyAdjustment(delta) }
            )

            // Speed Presets Header
            PresetsHeaderRow()

            // Proportional Bottom Control Area: Presets (max 52dp) + Switch/Buffer (max 76dp) + Keypad shrink together on compact screens
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val sectionGap = 8.dp
                val usableHeight = (maxHeight - sectionGap * 2).coerceAtLeast(180.dp)
                val presetRowHeight = (usableHeight * (0.68f / 6.68f)).coerceIn(28.dp, 52.dp)
                val switchRowHeight = (usableHeight * (1.0f / 6.68f)).coerceIn(36.dp, 76.dp)

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(sectionGap)
                ) {
                    PresetsButtonRow(
                        currentSpeed = currentSpeed,
                        presets = presets,
                        unitSystem = unitSystem,
                        onSelectPreset = { preset -> selectPreset(preset) },
                        onLongPressPreset = { index -> openPresetEditor(index) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(presetRowHeight)
                    )

                    RecallAndDisplayRow(
                        previousSpeed = previousSpeed,
                        keypadBuffer = keypadBuffer,
                        unitSystem = unitSystem,
                        onRecall = { swapPaces() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(switchRowHeight)
                    )

                    KeypadSection(
                        keypadBuffer = keypadBuffer,
                        onKeyPress = { key -> handleKeyPress(key) },
                        onSubmit = { submitKeypadPace() },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        }

        // Confirmation Dialog when turning off broadcasting
        if (showStopBroadcastingDialog) {
            Dialog(onDismissRequest = { showStopBroadcastingDialog = false }) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CharcoalBorder),
                    modifier = Modifier.fillMaxWidth().padding(8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Turn Off Broadcasting?",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = "Are you sure you want to stop broadcasting? Your Garmin watch or treadmill will lose connection to the foot pod.",
                            color = TextSecondary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showStopBroadcastingDialog = false },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(44.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                                border = BorderStroke(1.dp, CharcoalBorder)
                            ) {
                                Text("Cancel", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }

                            Button(
                                onClick = {
                                    showStopBroadcastingDialog = false
                                    onToggleAdvertising()
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(44.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFEF4444),
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Turn Off", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Edit Preset Dialog (0.0 - 24.0 km/h with 0.1 increments)
        if (editingPresetIndex != null) {
            Dialog(onDismissRequest = { editingPresetIndex = null }) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = CharcoalCard,
                    border = BorderStroke(1.dp, CharcoalBorder),
                    modifier = Modifier.fillMaxWidth().padding(4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Edit Preset #${(editingPresetIndex ?: 0) + 1}",
                                    color = TextPrimary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (unitSystem == "metric") {
                                        "Enter speed 0.0 – 24.0 km/h (0.1 increments)"
                                    } else {
                                        "Enter speed 0.0 – 14.9 mph (0.1 increments)"
                                    },
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            IconButton(
                                onClick = { editingPresetIndex = null },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = TextSecondary
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CharcoalSurface)
                                .border(1.dp, CharcoalBorder, RoundedCornerShape(12.dp))
                                .padding(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "TARGET SPEED",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp
                                    )
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(
                                            text = if (presetEditBuffer.isNotEmpty()) presetEditBuffer else "—",
                                            color = if (presetEditBuffer.isNotEmpty()) MintGreen else TextSecondary,
                                            fontSize = 32.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (unitSystem == "metric") "km/h" else "mph",
                                            color = TextSecondary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(bottom = 3.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val maxPresetInUnit = if (unitSystem == "metric") 24.0f else roundToTenth(kmhToMph(24.0f))
                            listOf(-0.5f, -0.1f, 0.1f, 0.5f).forEach { delta ->
                                OutlinedButton(
                                    onClick = {
                                        val cur = presetEditBuffer.toFloatOrNull() ?: 0f
                                        val next = roundToTenth(cur + delta)
                                        presetEditBuffer = String.format(Locale.US, "%.1f", next.coerceIn(0.0f, maxPresetInUnit))
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                                    border = BorderStroke(1.dp, CharcoalBorder),
                                    modifier = Modifier.weight(1f).height(38.dp),
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text(
                                        text = if (delta > 0) "+$delta" else "$delta",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }

                        val keys = listOf(
                            listOf("1", "2", "3"),
                            listOf("4", "5", "6"),
                            listOf("7", "8", "9"),
                            listOf(".", "0", "DEL")
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            keys.forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    row.forEach { key ->
                                        Keypad3DButton(
                                            text = key,
                                            modifier = Modifier.weight(1f).height(48.dp),
                                            onClick = { handlePresetKeypad(key) }
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { editingPresetIndex = null },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(48.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                                border = BorderStroke(1.dp, CharcoalBorder)
                            ) {
                                Text("Cancel", fontWeight = FontWeight.Bold)
                            }

                            Button(
                                onClick = { savePresetEdit() },
                                enabled = presetEditBuffer.isNotEmpty(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MintGreen,
                                    contentColor = CharcoalCard,
                                    disabledContainerColor = ButtonNeutralBg.copy(alpha = 0.5f),
                                    disabledContentColor = TextMuted
                                )
                            ) {
                                Text("Save Preset", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderSection(
    isAdvertising: Boolean,
    deviceCount: Int,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    var currentTime by remember {
        mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
    }

    var batteryLevel by remember {
        mutableStateOf(
            run {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 55
                if (pct in 1..100) pct else 55
            }
        )
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent != null) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    if (level >= 0 && scale > 0) {
                        val pct = ((level * 100f) / scale).roundToInt()
                        if (pct in 1..100) {
                            batteryLevel = pct
                        }
                    }
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(1000L)
        }
    }

    val view = LocalView.current
    val baseDensity = LocalDensity.current
    val savedCutoutRect by com.pacecast.app.ble.SpeedStateManager.cameraCutoutRect.collectAsState()

    val dm = context.resources.displayMetrics
    val activeCutoutRect = remember(savedCutoutRect, view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.rootWindowInsets?.displayCutout
                ?.boundingRects
                ?.filter { !it.isEmpty }
                ?.minByOrNull { it.top }
                ?: savedCutoutRect
        } else {
            savedCutoutRect
        }
    }

    val headerMetrics = remember(activeCutoutRect, dm.widthPixels, dm.density) {
        com.pacecast.app.ble.DynamicIslandGeometry.computeHeaderScale(
            screenWidthPx = dm.widthPixels,
            density = dm.density,
            holeRect = activeCutoutRect
        )
    }
    val s = headerMetrics.scale
    val wingMaxDp = (headerMetrics.availableWingDp - 12f).coerceAtLeast(110f).dp

    // Lock fontScale to 1.0 in the top bar so Android system font scaling never pushes text under the camera cutout
    val fixedFontDensity = remember(baseDensity.density) {
        Density(density = baseDensity.density, fontScale = 1f)
    }

    CompositionLocalProvider(LocalDensity provides fixedFontDensity) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = (6f * s).dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .then(
                        if (headerMetrics.hasCenteredCutout) Modifier.widthIn(max = wingMaxDp) else Modifier
                    )
                    .padding(end = (4f * s).dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy((10f * s).dp)
            ) {
                Text(
                    text = "PaceCast",
                    color = TextPrimary,
                    fontSize = (28f * s).sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.5f * s).sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
                Text(
                    text = currentTime,
                    color = TextSecondary,
                    fontSize = (20f * s).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.padding(bottom = (2f * s).dp)
                )
            }

            val infiniteTransition = rememberInfiniteTransition(label = "pulse")
            val pulseScale by infiniteTransition.animateFloat(
                initialValue = 0.85f,
                targetValue = 1.15f,
                animationSpec = infiniteRepeatable(
                    animation = tween(800),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulseScale"
            )

            val isConnected = isAdvertising && deviceCount > 0

            val (statusText, statusColor) = when {
                isConnected -> "Connected" to MintGreen
                isAdvertising -> "Broadcasting" to com.pacecast.app.ui.theme.ElectricBlue
                else -> "Standby" to TextSecondary
            }

            Row(
                modifier = Modifier.then(
                    if (headerMetrics.hasCenteredCutout) Modifier.widthIn(max = wingMaxDp) else Modifier
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((8f * s).dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape((20f * s).dp))
                        .background(if (isAdvertising) statusColor.copy(alpha = 0.12f) else CharcoalSurface)
                        .border(
                            width = 1.dp,
                            color = if (isAdvertising) statusColor.copy(alpha = 0.5f) else CharcoalBorder,
                            shape = RoundedCornerShape((20f * s).dp)
                        )
                        .clickable { onToggle() }
                        .padding(horizontal = (11f * s).dp, vertical = (6f * s).dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((7f * s).dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size((9f * s).dp)
                            .scale(if (isAdvertising) pulseScale else 1f)
                            .clip(CircleShape)
                            .background(if (isAdvertising) statusColor else TextMuted)
                    )
                    Text(
                        text = statusText,
                        color = statusColor,
                        fontSize = (14f * s).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                }

                Text(
                    text = "${batteryLevel}%",
                    color = Color(0xFF4ADE80),
                    fontSize = (16f * s).sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
private fun GarminPhoneLinkWarningBanner(watchName: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF332005))
            .border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "⚠️",
            fontSize = 18.sp
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$watchName Phone Link Active",
                color = Color(0xFFFDE68A),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
            Text(
                text = "If watch hangs on 'Connecting to FP', temporarily toggle off 'Phone Connection' on your watch (Controls menu), link to PaceCast, then turn it back on.",
                color = Color(0xFFFCD34D),
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun DynamicIslandPermissionBanner(
    onRequestPermission: () -> Unit,
    onDismiss: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var bannerWidthPx by remember { mutableStateOf(0f) }
    var isDismissing by remember { mutableStateOf(false) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val dismissProgress = if (bannerWidthPx > 0f) {
        (abs(offsetX.value) / bannerWidthPx).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size -> bannerWidthPx = size.width.toFloat() }
            .pointerInput(Unit) {
                var lastDragDelta = 0f
                detectHorizontalDragGestures(
                    onDragStart = { lastDragDelta = 0f },
                    onDragEnd = {
                        if (isDismissing) return@detectHorizontalDragGestures
                        val threshold = if (bannerWidthPx > 0f) bannerWidthPx * 0.30f else 180f
                        val isQuickFlick = abs(lastDragDelta) > 25f &&
                            abs(offsetX.value) > 40f &&
                            (lastDragDelta * offsetX.value > 0f)
                        if (abs(offsetX.value) >= threshold || isQuickFlick) {
                            isDismissing = true
                            val direction = if (offsetX.value >= 0f) 1f else -1f
                            val targetX = direction * (if (bannerWidthPx > 0f) bannerWidthPx * 1.15f else 1000f)
                            coroutineScope.launch {
                                offsetX.animateTo(
                                    targetValue = targetX,
                                    animationSpec = tween(durationMillis = 180)
                                )
                                currentOnDismiss()
                            }
                        } else {
                            coroutineScope.launch {
                                offsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring()
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        if (!isDismissing) {
                            coroutineScope.launch {
                                offsetX.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring()
                                )
                            }
                        }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (isDismissing) return@detectHorizontalDragGestures
                        change.consume()
                        lastDragDelta = dragAmount
                        coroutineScope.launch {
                            offsetX.snapTo(offsetX.value + dragAmount)
                        }
                    }
                )
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .graphicsLayer { alpha = (1f - dismissProgress * 0.85f).coerceIn(0f, 1f) }
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0A2216))
                .border(1.dp, MintGreen.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .clickable(enabled = !isDismissing) { onRequestPermission() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MintGreen)
                )
                Text(
                    text = "Dynamic Island: Tap to enable 'PaceCast Dynamic Island' in Accessibility for tap-to-restore",
                    color = MintGreen,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = "Enable Dynamic Island",
                tint = MintGreen,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}


@Composable
private fun CurrentPaceCard(
    speedKmh: Float,
    unitSystem: String,
    onToggleUnit: () -> Unit,
    onAdjust: (Float) -> Unit
) {
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val readoutFontSize = when {
        screenWidthDp >= 480 -> 66.sp
        screenWidthDp >= 430 -> 58.sp
        else -> 52.sp
    }

    val displaySpeed = if (unitSystem == "metric") speedKmh else kmhToMph(speedKmh)
    val displaySpeedUnit = if (unitSystem == "metric") "km/h" else "mph"
    val displayPace = if (unitSystem == "metric") formatPaceKm(speedKmh) else formatPaceMile(speedKmh)
    val displayPaceUnit = if (unitSystem == "metric") "/km" else "/mi"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CharcoalSurface)
            .border(1.dp, CharcoalBorder, RoundedCornerShape(16.dp)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top display area: Tap to switch km/h & /km <-> mph & /mi (compacted height, valid padding parameters)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleUnit() }
                .padding(start = 8.dp, top = 6.dp, end = 8.dp, bottom = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Speed Number & Unit
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = String.format(Locale.US, "%.1f", displaySpeed),
                        color = TextPrimary,
                        fontSize = readoutFontSize,
                        lineHeight = readoutFontSize,
                        letterSpacing = (-1.5).sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = displaySpeedUnit,
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(44.dp)
                        .background(CharcoalBorder)
                )

                // Pace Number & Unit
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = displayPace,
                        color = MintGreen,
                        fontSize = readoutFontSize,
                        lineHeight = readoutFontSize,
                        letterSpacing = (-1.5).sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = displayPaceUnit,
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
            }

            // Inline Labels: SPEED on left, Tap to switch hint in middle, PACE on right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SPEED",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )

                Text(
                    text = "Tap to switch to " + if (unitSystem == "metric") "mph · /Mi" else "km/h · /km",
                    color = TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )

                Text(
                    text = "PACE",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }
        }

        // Adjuster Buttons: ZERO padding under, left of '-', and right of '+'
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FlushMinusButton(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onSingleTap = { onAdjust(-0.1f) },
                onHoldTick = { onAdjust(-0.5f) }
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 6.dp)
            ) {
                Text(
                    text = "± 0.1",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Hold for 0.5",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }

            FlushPlusButton(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onSingleTap = { onAdjust(+0.1f) },
                onHoldTick = { onAdjust(+0.5f) }
            )
        }
    }
}

@Composable
private fun FlushMinusButton(
    modifier: Modifier = Modifier,
    onSingleTap: () -> Unit,
    onHoldTick: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 16.dp, bottomEnd = 0.dp))
            .background(ButtonNeutralBorder)
            .padding(bottom = if (isPressed) 1.dp else 4.dp)
            .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 14.dp, bottomEnd = 0.dp))
            .background(ButtonNeutralBg)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        onSingleTap()

                        val holdJob = coroutineScope.launch {
                            delay(450L)
                            while (isPressed) {
                                onHoldTick()
                                delay(190L)
                            }
                        }

                        tryAwaitRelease()
                        isPressed = false
                        holdJob.cancel()
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "−",
            color = Color.White,
            fontSize = 44.sp,
            lineHeight = 44.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun FlushPlusButton(
    modifier: Modifier = Modifier,
    onSingleTap: () -> Unit,
    onHoldTick: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 0.dp, bottomEnd = 16.dp))
            .background(MintGreenDark)
            .padding(bottom = if (isPressed) 1.dp else 4.dp)
            .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 0.dp, bottomEnd = 14.dp))
            .background(MintGreen)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        onSingleTap()

                        val holdJob = coroutineScope.launch {
                            delay(450L)
                            while (isPressed) {
                                onHoldTick()
                                delay(190L)
                            }
                        }

                        tryAwaitRelease()
                        isPressed = false
                        holdJob.cancel()
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "+",
            color = CharcoalCard,
            fontSize = 44.sp,
            lineHeight = 44.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PresetsHeaderRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "PRESETS",
            color = Color(0xFFB6B6B6),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
        Text(
            text = "Press and hold to change",
            color = Color(0xFFB6B6B6),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun PresetsButtonRow(
    currentSpeed: Float,
    presets: List<Float>,
    unitSystem: String,
    onSelectPreset: (Float) -> Unit,
    onLongPressPreset: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        presets.forEachIndexed { index, preset ->
            val displayPreset = getDisplayPresetSpeed(preset, unitSystem)
            val isSelected = if (unitSystem == "metric") {
                Math.abs(currentSpeed - preset) < 0.05f
            } else {
                Math.abs(roundToTenth(kmhToMph(currentSpeed)) - displayPreset) < 0.05f
            }
            PresetButton(
                displayPreset = displayPreset,
                isSelected = isSelected,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onClick = { onSelectPreset(preset) },
                onLongPress = { onLongPressPreset(index) }
            )
        }
    }
}

@Composable
private fun PresetButton(
    displayPreset: Float,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    var isPressed by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val label = if (displayPreset % 1f == 0f) String.format(Locale.US, "%.0f", displayPreset) else String.format(Locale.US, "%.1f", displayPreset)

    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) MintGreenDark else Color(0xFF111213))
            .padding(bottom = if (isPressed) 1.dp else 3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) MintGreen else CharcoalSurface)
            .pointerInput(displayPreset) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        val holdJob = coroutineScope.launch {
                            delay(1000L)
                            currentOnLongPress()
                        }
                        tryAwaitRelease()
                        isPressed = false
                        holdJob.cancel()
                    },
                    onTap = {
                        currentOnClick()
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val presetFontSize = minOf(maxHeight.value * 0.56f, maxWidth.value * 0.40f)
            .coerceIn(14f, 26f).sp

        Text(
            text = label,
            color = if (isSelected) CharcoalCard else TextPrimary,
            fontSize = presetFontSize,
            lineHeight = presetFontSize,
            letterSpacing = (-0.8).sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun RecallAndDisplayRow(
    previousSpeed: Float,
    keypadBuffer: String,
    unitSystem: String,
    onRecall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayPrevSpeed = if (unitSystem == "metric") previousSpeed else kmhToMph(previousSpeed)
    val displayUnit = if (unitSystem == "metric") "km/h" else "mph"

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Switch Box: shrinks proportionally with keypad rows and scales text to box height/width
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(14.dp))
                .background(ButtonNeutralBg)
                .border(1.dp, CharcoalBorder, RoundedCornerShape(14.dp))
                .clickable { onRecall() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            val switchNumberSize = minOf(maxHeight.value * 0.74f, maxWidth.value * 0.25f)
                .coerceIn(20f, 62f).sp
            val labelSize = (maxHeight.value * 0.18f).coerceIn(9f, 12f).sp
            val unitSize = (maxHeight.value * 0.20f).coerceIn(10f, 13f).sp
            val iconSize = (maxHeight.value * 0.22f).coerceIn(12f, 16f).dp

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(Locale.US, "%.1f", displayPrevSpeed),
                    color = TextPrimary,
                    fontSize = switchNumberSize,
                    lineHeight = switchNumberSize,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = (-1.5).sp,
                    maxLines = 1,
                    softWrap = false
                )

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "SWITCH",
                            color = TextSecondary,
                            fontSize = labelSize,
                            lineHeight = labelSize,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Swap interval pace",
                            tint = MintGreen,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                    Text(
                        text = displayUnit,
                        color = TextSecondary,
                        fontSize = unitSize,
                        lineHeight = unitSize,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Keypad Display (Buffer) Box: shrinks proportionally with keypad rows and scales up to 66.sp inside box
        val hasBuffer = keypadBuffer.isNotEmpty()
        val bufferBgColor = if (hasBuffer) Color(0xFFA3D6D6) else Color(0xFF545454)
        val bufferTextColor = if (hasBuffer) Color.Black else TextPrimary

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(14.dp))
                .background(bufferBgColor)
                .border(
                    width = 1.dp,
                    color = CharcoalBorder,
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            val bufferNumberSize = minOf(maxHeight.value * 0.78f, maxWidth.value * 0.27f)
                .coerceIn(22f, 66f).sp
            val labelSize = (maxHeight.value * 0.18f).coerceIn(9f, 12f).sp
            val unitSize = (maxHeight.value * 0.20f).coerceIn(10f, 13f).sp

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "BUFFER",
                        color = bufferTextColor,
                        fontSize = labelSize,
                        lineHeight = labelSize,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.2.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = displayUnit,
                        color = bufferTextColor,
                        fontSize = unitSize,
                        lineHeight = unitSize,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Text(
                    text = if (hasBuffer) keypadBuffer else "—",
                    color = bufferTextColor,
                    fontSize = bufferNumberSize,
                    lineHeight = bufferNumberSize,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = (-1.5).sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun KeypadSection(
    keypadBuffer: String,
    onKeyPress: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val keys = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf(".", "0", "DEL")
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Enter pace button positioned ABOVE numbers 1, 2 & 3
        val isEnabled = keypadBuffer.isNotEmpty()
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val enterFontSize = (maxHeight.value * 0.50f).coerceIn(16f, 32f).sp
            val arrowSize = (maxHeight.value * 0.52f).coerceIn(18f, 32f).dp

            Button(
                onClick = { if (isEnabled) onSubmit() },
                enabled = isEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MintGreen,
                    disabledContainerColor = ButtonNeutralBg.copy(alpha = 0.5f)
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Enter pace",
                        color = if (isEnabled) CharcoalCard else TextMuted,
                        fontSize = enterFontSize,
                        lineHeight = enterFontSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowRight,
                        contentDescription = null,
                        tint = if (isEnabled) CharcoalCard else TextMuted,
                        modifier = Modifier.size(arrowSize)
                    )
                }
            }
        }

        keys.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                row.forEach { key ->
                    Keypad3DButton(
                        text = key,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        onClick = { onKeyPress(key) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Keypad3DButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF111213))
            .padding(bottom = if (isPressed) 1.dp else 3.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF222527))
            .clickable(interactionSource = interactionSource, indication = null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        val keyFontSize = if (text == "DEL") {
            (maxHeight.value * 0.44f).coerceIn(16f, 32f).sp
        } else {
            (maxHeight.value * 0.64f).coerceIn(20f, 56f).sp
        }

        Text(
            text = text,
            color = Color.White,
            fontSize = keyFontSize,
            lineHeight = keyFontSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}
