package com.example.hardware

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Tracks real-time head yaw via rotation vector / gyroscope (with DisplayManager axis remapping)
 * and user movement/steps via step detector + accelerometer fallback for dead-reckoning room tracking.
 */
class HeadTrackerAndMotion(
    private val context: Context,
    private val onHeadYawChanged: (yawDeg: Float) -> Unit,
    private val onStepDetected: (posX: Float, posY: Float, stepRate: Float) -> Unit,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    private val rotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val stepSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val rotMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    private var active = false
    private var lastYawDeg = 0f
    private var gyroYawDeg = 0f
    private var lastGyroNs = 0L

    // Dead-reckoning spatial coordinates (in meters relative to calibration origin)
    private var posX = 0f
    private var posY = 0f
    private val recentStepTimestamps = ArrayDeque<Long>()

    // Accelerometer fallback peak detector for devices without TYPE_STEP_DETECTOR
    private var lastAccelMag = 9.8f
    private var lastStepPeakMs = 0L

    val hasGyroOrRotation: Boolean
        get() = rotationSensor != null || gyroSensor != null

    fun start() {
        if (active) return
        active = true
        lastGyroNs = 0L

        if (rotationSensor != null) {
            sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME)
        } else if (gyroSensor != null) {
            sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME)
        }

        if (stepSensor != null) {
            sensorManager.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_NORMAL)
        } else if (accelSensor != null) {
            sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    fun stop() {
        if (!active) return
        active = false
        sensorManager.unregisterListener(this)
    }

    fun resetOrigin(x: Float = 0f, y: Float = 0f) {
        posX = x
        posY = y
        recentStepTimestamps.clear()
    }

    fun currentPosition(): Pair<Float, Float> = posX to posY

    fun currentStepRate(): Float {
        pruneSteps(System.currentTimeMillis())
        return (recentStepTimestamps.size / 3.0f).coerceIn(0f, 10f)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
                val (axisX, axisY) = when (rotation) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rotMatrix, axisX, axisY, remappedMatrix)
                SensorManager.getOrientation(remappedMatrix, orientation)
                val yaw = ((Math.toDegrees(orientation[0].toDouble()).toFloat() % 360f) + 360f) % 360f
                lastYawDeg = smoothAngle(lastYawDeg, yaw, 0.25f)
                onHeadYawChanged(lastYawDeg)
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (rotationSensor == null) {
                    if (lastGyroNs != 0L) {
                        val dt = (event.timestamp - lastGyroNs) * 1e-9f
                        val deltaDeg = Math.toDegrees((event.values[2] * dt).toDouble()).toFloat()
                        gyroYawDeg = ((gyroYawDeg - deltaDeg) % 360f + 360f) % 360f
                        lastYawDeg = gyroYawDeg
                        onHeadYawChanged(lastYawDeg)
                    }
                    lastGyroNs = event.timestamp
                }
            }
            Sensor.TYPE_STEP_DETECTOR -> registerStep()
            Sensor.TYPE_ACCELEROMETER -> {
                if (stepSensor == null) {
                    val ax = event.values[0]
                    val ay = event.values[1]
                    val az = event.values[2]
                    val mag = sqrt(ax * ax + ay * ay + az * az)
                    val delta = mag - lastAccelMag
                    lastAccelMag = mag * 0.7f + lastAccelMag * 0.3f
                    val now = System.currentTimeMillis()
                    if (delta > 2.65f && now - lastStepPeakMs > 360L) {
                        lastStepPeakMs = now
                        registerStep()
                    }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun registerStep() {
        val now = System.currentTimeMillis()
        recentStepTimestamps.addLast(now)
        pruneSteps(now)
        val stepLengthMeters = 0.68f
        val rad = lastYawDeg * (PI.toFloat() / 180f)
        posX = (posX + sin(rad) * stepLengthMeters).coerceIn(-150f, 150f)
        posY = (posY + cos(rad) * stepLengthMeters).coerceIn(-150f, 150f)
        val rate = (recentStepTimestamps.size / 3.0f).coerceIn(0f, 10f)
        onStepDetected(posX, posY, rate)
    }

    private fun pruneSteps(nowMs: Long) {
        while (recentStepTimestamps.isNotEmpty() && nowMs - recentStepTimestamps.first() > 3000L) {
            recentStepTimestamps.removeFirst()
        }
    }

    private fun smoothAngle(prev: Float, target: Float, alpha: Float): Float {
        var diff = target - prev
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        if (abs(diff) < 0.15f) return prev
        return ((prev + diff * alpha) % 360f + 360f) % 360f
    }
}
