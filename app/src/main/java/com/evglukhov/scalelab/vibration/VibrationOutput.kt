package com.evglukhov.scalelab.vibration

/** Канал возбуждения вибромотором. Позволяет подменять вибрацию в тестах. */
interface VibrationOutput {
    val isSupported: Boolean
    val hasAmplitudeControl: Boolean

    /** Подаёт одиночный импульс длительностью [durationMs] и амплитудой 1..255. */
    fun pulse(durationMs: Long, amplitude: Int): Boolean
    fun stop()
}
