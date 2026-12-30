package com.evglukhov.scalelab.sensors

import com.evglukhov.scalelab.experiment.RecordingPhase
import kotlin.math.sqrt

/** Один отсчёт акселерометра: время события в наносекундах и ускорение по осям в м/с². */
data class MotionSample(
    val timestampNs: Long,
    val ax: Float,
    val ay: Float,
    val az: Float,
    val phase: RecordingPhase,
) {
    val magnitude: Float
        get() = sqrt(ax * ax + ay * ay + az * az)
}

/**
 * Кольцевой буфер отсчётов. Заполняется из потока доставки событий датчика,
 * читается из интерфейса и анализа — доступ синхронизирован.
 */
class SampleBuffer(private val capacity: Int = 200_000) {

    private val samples = ArrayDeque<MotionSample>(minOf(capacity, 4_096))
    private var dropped = 0

    @Synchronized
    fun add(sample: MotionSample) {
        if (samples.size >= capacity) {
            samples.removeFirst()
            dropped++
        }
        samples.addLast(sample)
    }

    @Synchronized
    fun snapshot(): List<MotionSample> = samples.toList()

    /** Последние [count] отсчётов — для обновления графика. */
    @Synchronized
    fun latest(count: Int): List<MotionSample> =
        if (samples.size <= count) samples.toList() else samples.subList(samples.size - count, samples.size).toList()

    @Synchronized
    fun size(): Int = samples.size

    @Synchronized
    fun droppedCount(): Int = dropped

    @Synchronized
    fun clear() {
        samples.clear()
        dropped = 0
    }
}
