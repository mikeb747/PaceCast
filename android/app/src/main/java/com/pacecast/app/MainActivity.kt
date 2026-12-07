package com.pacecast.app

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.pacecast.app.ble.BleForegroundService
import com.pacecast.app.ble.BleRscServer
import com.pacecast.app.ble.SpeedStateManager
import com.pacecast.app.ble.WatchConnectionDetector
import com.pacecast.app.ui.PaceCastScreen
import com.pacecast.app.ui.theme.PaceCastTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var bleServer: BleRscServer
    private lateinit var watchDetector: WatchConnectionDetector

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            bleServer.startAdvertising()
            BleForegroundService.startService(this)
            Toast.makeText(this, "Broadcasting started (PaceCast)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Bluetooth must be enabled to broadcast", Toast.LENGTH_SHORT).show()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (allGranted) {
            checkBluetoothAndAdvertise()
        } else {
            Toast.makeText(
                this,
                "Bluetooth & Location permissions required to broadcast RSC Foot Pod",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep Screen Awake on the treadmill console
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        enableFullScreenImmersive()

        SpeedStateManager.init(this)
        setupDisplayCutoutObserver()
        bleServer = BleRscServer(this)
        watchDetector = WatchConnectionDetector(this)
        watchDetector.start()

        lifecycleScope.launch {
            watchDetector.connectedWatchName.collect { name ->
                SpeedStateManager.updateActivePhoneLinkWatchName(name)
            }
        }

        // Start broadcasting immediately when the app is opened
        startAdvertisingWithPermissions()

        setContent {
            PaceCastTheme {
                PaceCastAppContent(
                    bleServer = bleServer,
                    onToggleAdvertising = {
                        toggleAdvertisingWithPermissions()
                    }
                )
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        captureDisplayCutout()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableFullScreenImmersive()
            captureDisplayCutout()
        }
    }

    private fun setupDisplayCutoutObserver() {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, windowInsets ->
            val cutout = windowInsets.displayCutout
            val holeRect = cutout?.boundingRects
                ?.filter { !it.isEmpty }
                ?.minByOrNull { it.top }
            if (holeRect != null) {
                SpeedStateManager.updateCameraCutoutRect(holeRect, this)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val nativeCutout = window.decorView.rootWindowInsets?.displayCutout
                com.pacecast.app.ble.DynamicIslandGeometry.extractCutoutPathBounds(nativeCutout)?.let { pathBounds ->
                    SpeedStateManager.updateCameraCutoutPathBounds(pathBounds, this)
                }
            }
            androidx.core.view.ViewCompat.onApplyWindowInsets(view, windowInsets)
        }
    }

    private fun captureDisplayCutout() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val cutout = window.decorView.rootWindowInsets?.displayCutout
            val holeRect = cutout?.boundingRects
                ?.filter { !it.isEmpty }
                ?.minByOrNull { it.top }
            if (holeRect != null) {
                SpeedStateManager.updateCameraCutoutRect(holeRect, this)
            }
            com.pacecast.app.ble.DynamicIslandGeometry.extractCutoutPathBounds(cutout)?.let { pathBounds ->
                SpeedStateManager.updateCameraCutoutPathBounds(pathBounds, this)
            }
        }
    }

    private fun enableFullScreenImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.navigationBarColor = android.graphics.Color.BLACK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).let { controller ->
            // Hide top status bar while keeping the bottom gesture navigation bar (gesture pill) visible
            controller.hide(WindowInsetsCompat.Type.statusBars())
            controller.show(WindowInsetsCompat.Type.navigationBars())
            controller.isAppearanceLightNavigationBars = false
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun startAdvertisingWithPermissions() {
        if (bleServer.isAdvertising.value) return

        val requiredPermissions = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requiredPermissions.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requiredPermissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requiredPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requiredPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (requiredPermissions.isEmpty()) {
            checkBluetoothAndAdvertise()
        } else {
            permissionLauncher.launch(requiredPermissions.toTypedArray())
        }
    }

    private fun checkBluetoothAndAdvertise() {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val bluetoothAdapter = bluetoothManager?.adapter

        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth is not supported on this device", Toast.LENGTH_SHORT).show()
            return
        }

        if (!bluetoothAdapter.isEnabled) {
            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableBtIntent)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            bleServer.startAdvertising()
            BleForegroundService.startService(this)
            Toast.makeText(this, "Broadcasting started (PaceCast)", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleAdvertisingWithPermissions() {
        if (bleServer.isAdvertising.value) {
            bleServer.stopAdvertising()
            BleForegroundService.stopService(this)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            Toast.makeText(this, "BLE Advertising Stopped", Toast.LENGTH_SHORT).show()
            return
        }

        startAdvertisingWithPermissions()
    }

    override fun onResume() {
        super.onResume()
        SpeedStateManager.setAppInForeground(true)
        if (bleServer.isAdvertising.value) {
            BleForegroundService.refreshOverlay(this)
        }
    }

    override fun onPause() {
        super.onPause()
        SpeedStateManager.setAppInForeground(false)
        if (bleServer.isAdvertising.value) {
            BleForegroundService.refreshOverlay(this)
        }
    }

    override fun onStop() {
        super.onStop()
        SpeedStateManager.setAppInForeground(false)
        // If we stopped broadcasting and the app is closed/backgrounded, do not keep any service or wake lock alive
        if (!bleServer.isAdvertising.value) {
            BleForegroundService.stopService(this)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            BleForegroundService.refreshOverlay(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        SpeedStateManager.setAppInForeground(false)
        watchDetector.stop()
        bleServer.shutdown()
        BleForegroundService.stopService(this)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@Composable
fun PaceCastAppContent(
    bleServer: BleRscServer,
    onToggleAdvertising: () -> Unit
) {
    var showSplash by remember { mutableStateOf(true) }
    val splashAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Hold for 1 full animated panda cycle (1740ms), then keep looping while smoothly cross-fading out
        delay(1740L)
        splashAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 700)
        )
        showSplash = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        PaceCastScreen(
            bleServer = bleServer,
            onToggleAdvertising = onToggleAdvertising
        )

        if (showSplash) {
            PaceCastSplashScreen(
                alpha = splashAlpha.value,
                onDismiss = { showSplash = false }
            )
        }
    }
}

@Composable
fun PaceCastSplashScreen(
    alpha: Float,
    onDismiss: () -> Unit
) {
    val splashBackground = Color(0xFFE0F1C9)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(splashBackground.copy(alpha = alpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageView(ctx).apply {
                        // CENTER_INSIDE centers at native 400x225px without ever enlarging/rescaling up
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        contentDescription = "PaceCast Splash"
                        val source = ImageDecoder.createSource(ctx.resources, R.raw.panda_splash)
                        val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                            decoder.setTargetSize(info.size.width, info.size.height)
                        }
                        setImageDrawable(drawable)
                        if (drawable is AnimatedImageDrawable) {
                            drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                            drawable.start()
                        }
                    }
                } else {
                    CenteredGifMovieView(ctx, R.raw.panda_splash)
                }
            },
            update = { view ->
                // Fade the native view directly so the GIF continues looping smoothly during cross-fade
                view.alpha = alpha
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && view is ImageView) {
                    val drawable = view.drawable as? AnimatedImageDrawable
                    if (drawable != null && !drawable.isRunning) {
                        drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        drawable.start()
                    }
                }
            },
            onRelease = { view ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && view is ImageView) {
                    (view.drawable as? AnimatedImageDrawable)?.stop()
                }
            }
        )
    }
}

/**
 * Lightweight API 26–27 fallback that plays a centered GIF from res/raw at its exact native
 * pixel dimensions without enlarging it.
 */
@Suppress("DEPRECATION")
private class CenteredGifMovieView(
    context: Context,
    rawResId: Int
) : View(context) {
    private val movie: Movie? = context.resources.openRawResource(rawResId).use { input ->
        Movie.decodeStream(input)
    }
    private var startTimeMs: Long = 0L

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val gif = movie ?: return
        val duration = gif.duration().takeIf { it > 0 } ?: 1740
        val now = SystemClock.uptimeMillis()
        if (startTimeMs == 0L) startTimeMs = now
        gif.setTime(((now - startTimeMs) % duration).toInt())

        val gifW = gif.width().toFloat()
        val gifH = gif.height().toFloat()
        if (gifW <= 0f || gifH <= 0f) return

        // Never enlarge beyond 1:1 native pixel size; only scale down if view is smaller than GIF
        val scale = minOf(1f, width / gifW, height / gifH)
        val left = (width - gifW * scale) / 2f
        val top = (height - gifH * scale) / 2f

        canvas.save()
        canvas.translate(left, top)
        if (scale < 1f) {
            canvas.scale(scale, scale)
        }
        gif.draw(canvas, 0f, 0f)
        canvas.restore()
        postInvalidateOnAnimation()
    }
}
