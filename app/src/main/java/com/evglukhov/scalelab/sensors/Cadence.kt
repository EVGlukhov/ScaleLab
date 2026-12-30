package com.evglukhov.scalelab.sensors

import kotlin.math.roundToLong

/** Статистика фактической частоты поступления событий датчика. */
data class CadenceStats(
    val sampleCount: Int,
    val durationSec: Double,
    val medianIntervalMs: Double,
    val p95IntervalMs: Double,
    val maxGapMs: Double,
    val effectiveRateHz: Double,
    val gapCount: Int,
)

object Cadence {

    /** Разрыв — интервал, превышающий медианный более чем в [gapFactor] раз. */
    const val GAP_FACTOR = 3.0

    fun compute(timestampsNs: List<Long>): CadenceStats {
        if (timestampsNs.size < 2) {
            return CadenceStats(timestampsNs.size, 0.0, 0.0, 0.0, 0.0, 0.0, 0)
        }
        val sorted = timestampsNs.sorted()
        val intervalsMs = ArrayList<Double>(sorted.size - 1)
        for (i in 1 until sorted.size) {
            intervalsMs.add((sorted[i] - sorted[i - 1]) / 1_000_000.0)
        }
        val sortedIntervals = intervalsMs.sorted()
        val median = percentile(sortedIntervals, 0.5)
        val p95 = percentile(sortedIntervals, 0.95)
        val maxGap = sortedIntervals.last()
        val durationSec = (sorted.last() - sorted.first()) / 1_000_000_000.0
        val rate = if (durationSec > 0) (sorted.size - 1) / durationSec else 0.0
        val threshold = median * GAP_FACTOR
        val gaps = sortedIntervals.count { it > threshold }
        return CadenceStats(
            sampleCount = sorted.size,
            durationSec = durationSec,
            medianIntervalMs = median,
            p95IntervalMs = p95,
            maxGapMs = maxGap,
            effectiveRateHz = rate,
            gapCount = gaps,
        )
    }

    /** Процентиль по отсортированному массиву, [fraction] в диапазоне 0..1. */
    fun percentile(sorted: List<Double>, fraction: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val index = ((sorted.size - 1) * fraction).coerceIn(0.0, (sorted.size - 1).toDouble())
        val lower = index.toInt()
        val upper = (lower + 1).coerceAtMost(sorted.size - 1)
        val weight = index - lower
        return sorted[lower] * (1 - weight) + sorted[upper] * weight
    }

    fun round1(value: Double): Double = (value * 10).roundToLong() / 10.0
}
