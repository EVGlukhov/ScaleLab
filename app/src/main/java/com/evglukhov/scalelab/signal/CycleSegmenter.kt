package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.sensors.MotionSample

/** Один цикл возбуждения: фон, импульс и затухание, идущие подряд во времени. */
data class CycleSegment(
    val index: Int,
    val baseline: List<MotionSample>,
    val pulse: List<MotionSample>,
    val decay: List<MotionSample>,
) {
    val response: List<MotionSample> get() = pulse + decay
    val all: List<MotionSample> get() = baseline + pulse + decay
}

/**
 * Разделяет запись на циклы по переходам фаз. Фазы в потоке повторяются
 * (BASELINE → PULSE → DECAY), поэтому границей цикла считается возврат к фону
 * или повторное начало импульса/затухания. Фрагмент без отклика циклом не считается.
 */
object CycleSegmenter {

    fun split(samples: List<MotionSample>): List<CycleSegment> {
        val result = ArrayList<CycleSegment>()
        var baseline = ArrayList<MotionSample>()
        var pulse = ArrayList<MotionSample>()
        var decay = ArrayList<MotionSample>()

        fun hasResponse() = pulse.isNotEmpty() || decay.isNotEmpty()
        fun flush() {
            if (hasResponse()) {
                result += CycleSegment(
                    index = result.size + 1,
                    baseline = baseline.toList(),
                    pulse = pulse.toList(),
                    decay = decay.toList(),
                )
            }
            baseline = ArrayList()
            pulse = ArrayList()
            decay = ArrayList()
        }

        var previousPhase: RecordingPhase? = null
        for (sample in samples) {
            // Границу цикла проверяем только на смене фазы, а не на каждом отсчёте.
            if (sample.phase != previousPhase) {
                when (sample.phase) {
                    RecordingPhase.BASELINE -> if (hasResponse()) flush()
                    RecordingPhase.PULSE -> if (pulse.isNotEmpty() || decay.isNotEmpty()) flush()
                    RecordingPhase.DECAY -> if (decay.isNotEmpty()) flush()
                }
            }
            when (sample.phase) {
                RecordingPhase.BASELINE -> baseline.add(sample)
                RecordingPhase.PULSE -> pulse.add(sample)
                RecordingPhase.DECAY -> decay.add(sample)
            }
            previousPhase = sample.phase
        }
        flush()
        return result
    }
}
