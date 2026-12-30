package com.evglukhov.scalelab.sensors

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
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
class MotionRecorder(context: Context) : MotionSource {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val buffer = SampleBuffer()
    private val currentPhase = AtomicReference(RecordingPhase.BASELINE)

    @Volatile
    private var recording = false

    override val isSupported: Boolean get() = accelerometer != null
    override val maxRange: Float get() = accelerometer?.maximumRange ?: 0f

    private var worker: HandlerThread? = null
    private var listener: SensorEventListener? = null

    private fun newListener() = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            synchronized(buffer) {
                if (!recording || listener !== this) return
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
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** Начинает запись с очисткой буфера. Возвращает false, если датчика нет. */
    override fun start(rate: Int): Boolean {
        val manager = sensorManager ?: return false
        val sensor = accelerometer ?: return false
        stop()
        buffer.clear()
        val thread = HandlerThread("ScaleLabMotion").apply { start() }
        worker = thread
        val callback = newListener()
        listener = callback
        recording = true
        val ok = try {
            manager.registerListener(callback, sensor, rate, Handler(thread.looper))
        } catch (_: SecurityException) {
            false
        }
        if (!ok) stop()
        return ok
    }

    override fun stop() {
        synchronized(buffer) { recording = false }
        listener?.let { sensorManager?.unregisterListener(it) }
        listener = null
        worker?.quitSafely()
        worker = null
    }

    override fun setPhase(phase: RecordingPhase) {
        currentPhase.set(phase)
    }

    override fun clear() {
        buffer.clear()
    }

    override fun samples(): List<MotionSample> = buffer.snapshot()

    override fun latest(count: Int): List<MotionSample> = buffer.latest(count)

    override fun droppedCount(): Int = buffer.droppedCount()
}
