package com.example.ui

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.R
import com.example.auth.findActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pure pitch-black immersion screen (#000000).
 * Strictly obeys the core rule: NO menus, NO images, NO visual telemetry or counters.
 * ONLY a single ultra-discreet flashlight toggle button near bottom-center.
 * - System Back: smooth fade-out ending ("Fim suave")
 * - Hold anywhere for 3 seconds: immediate emergency stop (kills audio & torch, restores brightness)
 */
@Composable
fun ExperienceScreen(
    torchRequestedOn: Boolean,
    torchVisuallyLit: Boolean,
    onToggleFlashlight: () -> Unit,
    onSmoothExit: () -> Unit,
    onEmergencyExit: () -> Unit,
) {
    // System back triggers gentle slow fade-out so the immersion pulls away without a harsh cut
    BackHandler { onSmoothExit() }

    val context = LocalContext.current
    val activity: Activity? = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    var holdProgress by remember { mutableFloatStateOf(0f) }
    var holdOrigin by remember { mutableStateOf<Offset?>(null) }

    // Keep screen on, dim brightness to near-black, hide system bars; restore immediately on exit!
    DisposableEffect(activity) {
        val window = activity?.window
        val prevBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }

        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window?.attributes = window?.attributes?.apply {
            screenBrightness = 0.01f
        }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.attributes = window?.attributes?.apply {
                screenBrightness = prevBrightness
            }
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surfaceContainerLowest) // Pure #000000
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = { offset ->
                        holdOrigin = offset
                        holdProgress = 0f
                        var completed = false
                        val job = scope.launch {
                            val totalMs = 3000L
                            val stepMs = 40L
                            var elapsed = 0L
                            while (elapsed < totalMs) {
                                delay(stepMs)
                                elapsed += stepMs
                                holdProgress = (elapsed.toFloat() / totalMs).coerceIn(0f, 1f)
                            }
                            completed = true
                            onEmergencyExit()
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (!completed) {
                                job.cancel()
                                holdProgress = 0f
                                holdOrigin = null
                            }
                        }
                    }
                )
            }
            .testTag("experience_black_canvas"),
    ) {
        // Ultra-subtle hold progress ring ONLY while user actively holds screen for 3s emergency stop
        val origin = holdOrigin
        if (origin != null && holdProgress > 0.05f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = 38.dp.toPx()
                drawArc(
                    color = colors.onBackground.copy(alpha = 0.28f),
                    startAngle = -90f,
                    sweepAngle = holdProgress * 360f,
                    useCenter = false,
                    topLeft = Offset(origin.x - radius, origin.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        // The single discreet flashlight button — nothing else on screen
        val iconColor = when {
            torchRequestedOn && torchVisuallyLit -> colors.secondary.copy(alpha = 0.55f)
            torchRequestedOn && !torchVisuallyLit -> colors.secondary.copy(alpha = 0.14f) // Flickers faintly with dying bulb!
            else -> colors.onBackground.copy(alpha = 0.18f)
        }

        IconButton(
            onClick = onToggleFlashlight,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 36.dp)
                .size(64.dp)
                .background(colors.onBackground.copy(alpha = 0.03f), CircleShape)
                .testTag("experience_flashlight_button"),
        ) {
            Icon(
                imageVector = if (torchRequestedOn) Icons.Rounded.FlashlightOn else Icons.Outlined.FlashlightOff,
                contentDescription = stringResource(
                    if (torchRequestedOn) R.string.cd_torch_off else R.string.cd_torch_on
                ),
                tint = iconColor,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}
