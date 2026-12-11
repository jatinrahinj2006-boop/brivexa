package io.github.jatinrahinj.brivexa.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface

data class MotionReading(
    val hasGyro: Boolean,
    val hasAccel: Boolean,
    val gyro: FloatArray = FloatArray(3),
    val accel: FloatArray = FloatArray(3),
    val bias: FloatArray = FloatArray(3),
    /** Display rotation (Surface.ROTATION_*); samples are already in this frame. */
    val rotation: Int = Surface.ROTATION_0,
) {
    val isLandscape: Boolean
        get() = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
}

class SensorPipeline(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.NSD_SERVICE.let { Context.SENSOR_SERVICE }) as SensorManager
    private val gyroSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val hasGyro: Boolean = gyroSensor != null
    val hasAccel: Boolean = accelSensor != null

    @Volatile
    private var latestGyro = FloatArray(3)

    @Volatile
    private var latestAccel = FloatArray(3)

    @Volatile
    private var gyroBias = FloatArray(3)

    @Volatile
    private var calibrating = false
    private var calCount = 0
    private var calAccum = DoubleArray(3)

    /** Display rotation used to express samples in the user's screen frame. */
    @Volatile
    private var screenRotation: Int = Surface.ROTATION_0

    fun setScreenRotation(rotation: Int) {
        screenRotation = rotation
    }

    fun currentRotation(): Int = screenRotation

    fun start(samplingPeriodUs: Int = SensorManager.SENSOR_DELAY_GAME) {
        gyroSensor?.let { sensorManager.registerListener(this, it, samplingPeriodUs) }
        accelSensor?.let { sensorManager.registerListener(this, it, samplingPeriodUs) }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        latestGyro = FloatArray(3)
        latestAccel = FloatArray(3)
    }

    fun startCalibration() {
        calAccum = DoubleArray(3)
        calCount = 0
        calibrating = true
    }

    fun isCalibrating(): Boolean = calibrating

    fun resetBias() {
        gyroBias = FloatArray(3)
    }

    fun snapshot(): MotionReading {
        val rotation = screenRotation
        val rawGyro = floatArrayOf(
            latestGyro[0] - gyroBias[0],
            latestGyro[1] - gyroBias[1],
            latestGyro[2] - gyroBias[2],
        )
        return MotionReading(
            hasGyro = hasGyro,
            hasAccel = hasAccel,
            gyro = rotateVectorToScreenFrame(rotation, rawGyro[0], rawGyro[1], rawGyro[2]),
            accel = rotateVectorToScreenFrame(rotation, latestAccel[0], latestAccel[1], latestAccel[2]),
            bias = gyroBias.copyOf(),
            rotation = rotation,
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE, Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> {
                latestGyro = floatArrayOf(event.values[0], event.values[1], event.values[2])
                if (calibrating) {
                    calAccum[0] += event.values[0]
                    calAccum[1] += event.values[1]
                    calAccum[2] += event.values[2]
                    calCount++
                    if (calCount >= 150) {
                        gyroBias = floatArrayOf(
                            (calAccum[0] / calCount).toFloat(),
                            (calAccum[1] / calCount).toFloat(),
                            (calAccum[2] / calCount).toFloat(),
                        )
                        calibrating = false
                    }
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                latestAccel = floatArrayOf(event.values[0], event.values[1], event.values[2])
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/**
 * Rotates a sensor vector from the fixed device frame into the current screen
 * frame, so "up" on screen is always up no matter how the phone is held. Z is
 * untouched because it points out of the display in every rotation.
 */
internal fun rotateVectorToScreenFrame(rotation: Int, x: Float, y: Float, z: Float): FloatArray {
    val (sx, sy) = when (rotation) {
        Surface.ROTATION_90 -> -y to x
        Surface.ROTATION_180 -> -x to -y
        Surface.ROTATION_270 -> y to -x
        else -> x to y
    }
    return floatArrayOf(sx, sy, z)
}
