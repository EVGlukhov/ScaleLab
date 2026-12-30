package com.evglukhov.scalelab.sensors

import com.evglukhov.scalelab.experiment.RecordingPhase

/** Источник отсчётов акселерометра. Позволяет подменять запись в тестах. */
interface MotionSource {
    val isSupported: Boolean
    val maxRange: Float

    fun start(rate: Int = android.hardware.SensorManager.SENSOR_DELAY_GAME): Boolean
    fun stop()
    fun setPhase(phase: RecordingPhase)

    /** Очищает буфер, чтобы данные прошлой установки не попали в новую. */
    fun clear()

    fun samples(): List<MotionSample>
    fun latest(count: Int): List<MotionSample>
    fun droppedCount(): Int
}
