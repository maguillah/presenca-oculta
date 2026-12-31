package com.example.hardware

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Controls the real hardware flashlight via CameraManager.setTorchMode (no CAMERA permission needed on API 23+).
 * Simulates a dying weak battery flickering unpredictably; proximity to the Presence dramatically worsens flickering.
 */
class FlickerTorchController(
    context: Context,
    private val scope: CoroutineScope,
    private val onBuzzLevelChanged: (buzz: Float, visuallyLit: Boolean) -> Unit,
    private val onClickSound: (turnedOn: Boolean) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val torchCameraId: String? = findTorchCameraId()
    private val rng = Random(System.nanoTime())

    private var flickerJob: Job? = null
    @Volatile var isRequestedOn: Boolean = false
        private set
    @Volatile var presenceProximity: Float = 0f // 0 = far, 1 = right beside user

    val hasFlashlight: Boolean
        get() = torchCameraId != null

    fun toggle(): Boolean {
        setEnabled(!isRequestedOn)
        return isRequestedOn
    }

    fun setEnabled(enabled: Boolean) {
        if (isRequestedOn == enabled) return
        isRequestedOn = enabled
        onClickSound(enabled)

        if (!enabled) {
            flickerJob?.cancel()
            flickerJob = null
            applyHardwareTorch(false, strength = 1)
            onBuzzLevelChanged(0f, false)
            return
        }

        flickerJob?.cancel()
        flickerJob = scope.launch {
            while (isActive && isRequestedOn) {
                val prox = presenceProximity.coerceIn(0f, 1f)
                // Occasional dying-battery drop-out that intensifies sharply when the Presence closes in
                val dropChance = 0.08f + prox * 0.44f
                val shouldFlicker = rng.nextFloat() < dropChance
                if (shouldFlicker) {
                    applyHardwareTorch(false, strength = 1)
                    onBuzzLevelChanged(0.28f + prox * 0.55f, false)
                    delay(rng.nextLong(45L, (160L + prox * 210f).toLong()))

                    if (isActive && isRequestedOn) {
                        val weakLevel = if (rng.nextBoolean()) 1 else 2
                        applyHardwareTorch(true, strength = weakLevel)
                        onBuzzLevelChanged(0.85f + prox * 0.15f, true)
                        delay(rng.nextLong(60L, 190L))
                    }
                } else {
                    applyHardwareTorch(true, strength = 1) // Weak dim level when supported (API 33+)
                    onBuzzLevelChanged(0.32f + prox * 0.48f, true)
                    delay(rng.nextLong((180L - prox * 110f).toLong().coerceAtLeast(65L), 460L))
                }
            }
        }
    }

    fun forceOffImmediate() {
        isRequestedOn = false
        flickerJob?.cancel()
        flickerJob = null
        applyHardwareTorch(false, strength = 1)
        onBuzzLevelChanged(0f, false)
    }

    private fun applyHardwareTorch(on: Boolean, strength: Int) {
        val id = torchCameraId ?: return
        try {
            if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val maxLevel = cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                if (maxLevel > 1) {
                    val target = strength.coerceIn(1, maxLevel)
                    cameraManager.turnOnTorchWithStrengthLevel(id, target)
                    return
                }
            }
            cameraManager.setTorchMode(id, on)
        } catch (e: Exception) {
            Log.w(TAG, "Torch control unavailable: ${e.message}")
        }
    }

    private fun findTorchCameraId(): String? = try {
        cameraManager.cameraIdList.firstOrNull { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "FlickerTorch"
    }
}
