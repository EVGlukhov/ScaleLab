package com.evglukhov.scalelab.signal

import kotlin.math.ceil

/** Приведение нерегулярных отсчётов к равномерной сетке. Большие разрывы не заполняются. */
object Resampler {

    /**
     * Находит самый длинный непрерывный сегмент (без разрывов больше [gapThresholdSec])
     * и линейно пересэмплирует его с частотой [rateHz].
     */
    fun longestUniformSegment(
        timesSec: DoubleArray,
        values: DoubleArray,
        gapThresholdSec: Double,
        rateHz: Double,
    ): DoubleArray {
        if (values.size < 2 || timesSec.size != values.size || rateHz <= 0.0) {
            return DoubleArray(0)
        }
        var bestStart = 0
        var bestEnd = 0
        var segStart = 0
        for (i in 1 until timesSec.size) {
            if (timesSec[i] - timesSec[i - 1] > gapThresholdSec) {
                if (i - 1 - segStart > bestEnd - bestStart) {
                    bestStart = segStart
                    bestEnd = i - 1
                }
                segStart = i
            }
        }
        if (timesSec.size - 1 - segStart > bestEnd - bestStart) {
            bestStart = segStart
            bestEnd = timesSec.size - 1
        }
        val segTimes = timesSec.copyOfRange(bestStart, bestEnd + 1)
        val segValues = values.copyOfRange(bestStart, bestEnd + 1)
        return resampleLinear(segTimes, segValues, rateHz)
    }

    /** Линейная интерполяция на равномерную сетку с шагом 1/[rateHz]. */
    fun resampleLinear(timesSec: DoubleArray, values: DoubleArray, rateHz: Double): DoubleArray {
        if (values.size < 2 || timesSec.size != values.size || rateHz <= 0.0) {
            return DoubleArray(0)
        }
        val duration = timesSec.last() - timesSec.first()
        if (duration <= 0.0) return DoubleArray(0)
        // Допуск гасит ошибку плавающей точки на точных границах сетки.
        val count = ceil(duration * rateHz - 1e-9).toInt() + 1
        val out = DoubleArray(count)
        var cursor = 0
        for (i in 0 until count) {
            val t = timesSec.first() + i / rateHz
            while (cursor < timesSec.size - 2 && timesSec[cursor + 1] < t) cursor++
            val t0 = timesSec[cursor]
            val t1 = timesSec[cursor + 1]
            val v0 = values[cursor]
            val v1 = values[cursor + 1]
            val ratio = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0.0, 1.0) else 0.0
            out[i] = v0 + (v1 - v0) * ratio
        }
        return out
    }
}
