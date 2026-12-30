package com.evglukhov.scalelab.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.evglukhov.scalelab.experiment.RecordingPhase
import java.util.concurrent.atomic.AtomicReference

/**
 * Запись акселерометра в фоновом потоке доставки событий датчика.
 * Исходные значения сохраняются без фильтрации.
 */
class MotionRecorder(context: Context) {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val buffer = SampleBuffer()
    private val currentPhase = AtomicReference(RecordingPhase.BASELINE)

    @Volatile
    private var recording = false

    val isSupported: Boolean get() = accelerometer != null
    val maxRange: Float get() = accelerometer?.maximumRange ?: 0f

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!recording) return
            val values = event.values
            buffer.add(
                MotionSample(
                    timestampNs = event.timestamp,
                    ax = values[0],
                    ay = values[1],
                    az = values[2],
                    phase = currentPhase.get(),
                ),
            )
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** Начинает запись с очисткой буфера. Возвращает false, если датчика нет. */
    fun start(rate: Int = SensorManager.SENSOR_DELAY_GAME): Boolean {
        val manager = sensorManager ?: return false
        val sensor = accelerometer ?: return false
        buffer.clear()
        recording = true
        val ok = manager.registerListener(listener, sensor, rate)
        if (!ok) recording = false
        return ok
    }

    fun stop() {
        recording = false
        sensorManager?.unregisterListener(listener)
    }

    fun setPhase(phase: RecordingPhase) {
        currentPhase.set(phase)
    }

    fun samples(): List<MotionSample> = buffer.snapshot()

    fun latest(count: Int): List<MotionSample> = buffer.latest(count)

    fun droppedCount(): Int = buffer.droppedCount()
}
