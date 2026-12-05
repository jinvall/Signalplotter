package com.example.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.example.engine.RssiNavigationEngine
import com.example.model.HeadingSourceMode
import com.example.model.SensorTelemetry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class DeviceSensorTracker(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val rotationVectorSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gameRotationVectorSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val linearAccelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val stepDetectorSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)

    private val hasCompass = rotationVectorSensor != null || (accelSensor != null && magnetSensor != null)
    private val hasRelativeGyro = !hasCompass && (gameRotationVectorSensor != null || gyroSensor != null)
    private val headingMode: HeadingSourceMode = when {
        hasCompass -> HeadingSourceMode.MAGNETIC_COMPASS
        hasRelativeGyro -> HeadingSourceMode.GYRO_RELATIVE
        else -> HeadingSourceMode.MANUAL_RELATIVE
    }
    private val hasMotion = linearAccelSensor != null || stepDetectorSensor != null || gyroSensor != null || gameRotationVectorSensor != null

    private val _telemetry = MutableStateFlow(
        SensorTelemetry(
            hasCompassSensor = hasCompass,
            hasRelativeGyroSensor = hasRelativeGyro,
            hasMotionSensor = hasMotion,
            headingSourceMode = headingMode
        )
    )
    val telemetry: StateFlow<SensorTelemetry> = _telemetry.asStateFlow()

    private var isStarted = false
    private var smoothedSin = 0.0
    private var smoothedCos = 1.0
    private var hasInitialAzimuth = false

    private var relativeZeroOffsetDeg = 0f
    private var hasRelativeZeroOffset = false
    private var gyroIntegratedYawDeg = 0.0
    private var lastGyroTimestampNs = 0L
    private var manualFacingDeg = 0f

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravity = false
    private var hasMagnetic = false

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var lastMovementMs = 0L
    private var lastAccelStepMs = 0L
    private var stepCount = 0
    private var lastAngularVel = 0f
    private var lastPitch = 0f
    private var lastRoll = 0f
    private var compassCalibrated = false

    private var pdrX = 0.0
    private var pdrY = 0.0
    private val strideLengthMeters = 0.72

    fun start() {
        if (isStarted) return
        isStarted = true
        lastGyroTimestampNs = 0L

        when (headingMode) {
            HeadingSourceMode.MAGNETIC_COMPASS -> {
                rotationVectorSensor?.let {
                    sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
                }
                if (rotationVectorSensor == null && accelSensor != null && magnetSensor != null) {
                    sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_UI)
                    sensorManager.registerListener(this, magnetSensor, SensorManager.SENSOR_DELAY_UI)
                }
            }
            HeadingSourceMode.GYRO_RELATIVE -> {
                gameRotationVectorSensor?.let {
                    sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
                }
                if (gameRotationVectorSensor == null && accelSensor != null) {
                    // Used strictly to project gyroscope rate onto gravity axis for orientation-agnostic yaw
                    sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_UI)
                }
            }
            HeadingSourceMode.MANUAL_RELATIVE -> Unit
        }

        linearAccelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        gyroSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        stepDetectorSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        sensorManager.unregisterListener(this)
    }

    fun resetRelativeHeadingZero() {
        when (headingMode) {
            HeadingSourceMode.GYRO_RELATIVE -> {
                if (gameRotationVectorSensor != null && hasInitialAzimuth) {
                    val rawSmoothed = RssiNavigationEngine.normalizeDegrees(
                        Math.toDegrees(atan2(smoothedSin, smoothedCos)).toFloat()
                    )
                    relativeZeroOffsetDeg = rawSmoothed
                    hasRelativeZeroOffset = true
                } else {
                    gyroIntegratedYawDeg = 0.0
                    relativeZeroOffsetDeg = 0f
                    hasRelativeZeroOffset = true
                    smoothedSin = 0.0
                    smoothedCos = 1.0
                    hasInitialAzimuth = true
                }
            }
            HeadingSourceMode.MANUAL_RELATIVE -> {
                manualFacingDeg = 0f
            }
            HeadingSourceMode.MAGNETIC_COMPASS -> Unit
        }
        emitTelemetry(System.currentTimeMillis())
    }

    fun setManualFacing(deg: Float) {
        manualFacingDeg = RssiNavigationEngine.normalizeDegrees(deg)
        lastMovementMs = System.currentTimeMillis()
        emitTelemetry(lastMovementMs)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                if (headingMode == HeadingSourceMode.MAGNETIC_COMPASS) {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    updateOrientation(orientationAngles)
                }
            }

            Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                if (headingMode == HeadingSourceMode.GYRO_RELATIVE) {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)
                    val rawDeg = RssiNavigationEngine.normalizeDegrees(
                        Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
                    )
                    if (!hasRelativeZeroOffset) {
                        relativeZeroOffsetDeg = rawDeg
                        hasRelativeZeroOffset = true
                    }
                    updateOrientation(orientationAngles)
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, gravity, 0, 3)
                hasGravity = true
                if (headingMode == HeadingSourceMode.MAGNETIC_COMPASS && hasMagnetic && rotationVectorSensor == null) {
                    if (SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        updateOrientation(orientationAngles)
                    }
                }
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                hasMagnetic = true
                if (headingMode == HeadingSourceMode.MAGNETIC_COMPASS && hasGravity && rotationVectorSensor == null) {
                    if (SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        updateOrientation(orientationAngles)
                    }
                }
            }

            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val mag = sqrt(
                    event.values[0] * event.values[0] +
                        event.values[1] * event.values[1] +
                        event.values[2] * event.values[2]
                )
                if (mag > 0.75f) {
                    lastMovementMs = now
                    // Fallback PDR step peak detector when hardware step detector is unavailable
                    if (stepDetectorSensor == null && mag > 1.85f && (now - lastAccelStepMs) > 480L) {
                        lastAccelStepMs = now
                        advanceStepPdr()
                    }
                }
                emitTelemetry(now)
            }

            Sensor.TYPE_GYROSCOPE -> {
                lastAngularVel = sqrt(
                    event.values[0] * event.values[0] +
                        event.values[1] * event.values[1] +
                        event.values[2] * event.values[2]
                )
                if (lastAngularVel > 0.25f) {
                    lastMovementMs = now
                }
                if (headingMode == HeadingSourceMode.GYRO_RELATIVE && gameRotationVectorSensor == null) {
                    if (lastGyroTimestampNs != 0L) {
                        val dt = (event.timestamp - lastGyroTimestampNs) / 1_000_000_000.0
                        if (dt in 0.0005..0.5) {
                            // Project angular velocity onto gravity axis if available; else use screen Z-axis
                            val yawRateRadPerSec = if (hasGravity) {
                                val gMag = sqrt(
                                    gravity[0] * gravity[0] +
                                        gravity[1] * gravity[1] +
                                        gravity[2] * gravity[2]
                                ).toDouble()
                                if (gMag > 1.0) {
                                    -(event.values[0] * gravity[0] +
                                        event.values[1] * gravity[1] +
                                        event.values[2] * gravity[2]) / gMag
                                } else {
                                    -event.values[2].toDouble()
                                }
                            } else {
                                -event.values[2].toDouble()
                            }
                            if (kotlin.math.abs(yawRateRadPerSec) > 0.015) {
                                gyroIntegratedYawDeg += Math.toDegrees(yawRateRadPerSec * dt)
                                val norm = RssiNavigationEngine.normalizeDegrees(gyroIntegratedYawDeg.toFloat())
                                val rad = norm * PI / 180.0
                                smoothedSin = sin(rad)
                                smoothedCos = cos(rad)
                                hasInitialAzimuth = true
                            }
                        }
                    }
                    lastGyroTimestampNs = event.timestamp
                }
                emitTelemetry(now)
            }

            Sensor.TYPE_STEP_DETECTOR -> {
                lastMovementMs = now
                advanceStepPdr()
                emitTelemetry(now)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            compassCalibrated = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
            emitTelemetry(System.currentTimeMillis())
        }
    }

    private fun advanceStepPdr() {
        stepCount++
        val azRad = currentAzimuthDegrees() * PI / 180.0
        pdrX += sin(azRad) * strideLengthMeters
        pdrY += cos(azRad) * strideLengthMeters
    }

    private fun updateOrientation(angles: FloatArray) {
        val rawAzimuthDeg = RssiNavigationEngine.normalizeDegrees(Math.toDegrees(angles[0].toDouble()).toFloat())
        val rad = rawAzimuthDeg * PI / 180.0
        val alpha = if (hasInitialAzimuth) 0.22 else 1.0
        smoothedSin = alpha * sin(rad) + (1.0 - alpha) * smoothedSin
        smoothedCos = alpha * cos(rad) + (1.0 - alpha) * smoothedCos
        hasInitialAzimuth = true

        lastPitch = Math.toDegrees(angles[1].toDouble()).toFloat()
        lastRoll = Math.toDegrees(angles[2].toDouble()).toFloat()
        emitTelemetry(System.currentTimeMillis())
    }

    private fun currentAzimuthDegrees(): Float {
        return when (headingMode) {
            HeadingSourceMode.MAGNETIC_COMPASS -> {
                if (hasInitialAzimuth) {
                    RssiNavigationEngine.normalizeDegrees(Math.toDegrees(atan2(smoothedSin, smoothedCos)).toFloat())
                } else {
                    0f
                }
            }
            HeadingSourceMode.GYRO_RELATIVE -> {
                if (hasInitialAzimuth) {
                    val raw = Math.toDegrees(atan2(smoothedSin, smoothedCos)).toFloat()
                    RssiNavigationEngine.normalizeDegrees(raw - relativeZeroOffsetDeg)
                } else {
                    0f
                }
            }
            HeadingSourceMode.MANUAL_RELATIVE -> manualFacingDeg
        }
    }

    private fun emitTelemetry(nowMs: Long) {
        val azimuthDeg = currentAzimuthDegrees()
        val moving = (nowMs - lastMovementMs) < 1800L
        _telemetry.value = SensorTelemetry(
            azimuthDeg = azimuthDeg,
            pitchDeg = lastPitch,
            rollDeg = lastRoll,
            isCompassCalibrated = compassCalibrated,
            hasCompassSensor = hasCompass,
            hasRelativeGyroSensor = hasRelativeGyro,
            hasMotionSensor = hasMotion,
            headingSourceMode = headingMode,
            manualFacingDeg = manualFacingDeg,
            isMoving = moving,
            stepCountSession = stepCount,
            angularVelocityRadSec = lastAngularVel,
            pdrX = pdrX,
            pdrY = pdrY
        )
    }
}
