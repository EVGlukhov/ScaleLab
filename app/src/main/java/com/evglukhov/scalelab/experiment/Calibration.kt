package com.evglukhov.scalelab.experiment

enum class CalibrationStep { SETUP, EMPTY, LOAD, COMPLETE }

data class Coin(val label: String, val mg: Long)

// Номинальная масса обычных монет Банка России. Варианты до смены металла указаны отдельно.
val coins = listOf(
    Coin("1 ₽", 3000), Coin("2 ₽", 5000), Coin("5 ₽", 6000), Coin("10 ₽", 5630),
    Coin("1 ₽", 3250), Coin("2 ₽", 5100), Coin("5 ₽", 6450),
)

const val REPEATS = 5

data class CoinSet(val ones: Int = 0, val twos: Int = 0, val fives: Int = 0, val tens: Int = 0) {
    val counts = listOf(ones, twos, fives, tens)
    val massMg = counts.zip(coins).sumOf { (n, coin) -> n * coin.mg }
    val description = counts.zip(coins).filter { it.first > 0 }
        .joinToString(" + ") { (n, coin) -> "$n × ${coin.label}" }
}

val tableLoads = listOf(
    CoinSet(ones = 1), CoinSet(twos = 1), CoinSet(tens = 1), CoinSet(fives = 1),
    CoinSet(twos = 2), CoinSet(fives = 2), CoinSet(twos = 3), CoinSet(tens = 3),
    CoinSet(tens = 4), CoinSet(tens = 4, fives = 2), CoinSet(1, 3, 2, 4),
)

val reverseLoads = listOf(
    CoinSet(1, 3, 2, 4), CoinSet(tens = 4), CoinSet(fives = 2), CoinSet(twos = 1),
)

enum class CalibrationMode(val label: String) {
    MANUAL("Обычный"), TABLE("10 монет"), REVERSE("Обратный тест")
}

data class LoadStats(val mean: Double, val spread: Double, val zero: Double? = null)


data class Calibration(
    val step: CalibrationStep = CalibrationStep.SETUP,
    val ids: List<String> = emptyList(),
    val readings: List<Double> = emptyList(),
    val coin: Coin = coins[1],
    val count: Int = 1,
    val mode: CalibrationMode = CalibrationMode.MANUAL,
    val warmups: Int = 0,
    val baseline: Double? = null,
    val stats: List<LoadStats> = emptyList(),
) {
    val table get() = mode != CalibrationMode.MANUAL
    val reverse get() = mode == CalibrationMode.REVERSE
    val loads get() = if (reverse) reverseLoads else tableLoads
    val stageCount get() = loads.size * 2 + 1
    val stage get() = when (step) {
        CalibrationStep.SETUP -> 0
        CalibrationStep.EMPTY -> stats.size * 2 + 1
        CalibrationStep.LOAD -> stats.size * 2 + 2
        CalibrationStep.COMPLETE -> stageCount
    }

    // Два соседних пустых блока дают локальную оценку нуля для этой нагрузки.
    fun localDelta(index: Int): Double? {
        val before = if (index == 0) baseline else stats[index - 1].zero
        val after = stats[index].zero ?: return null
        return stats[index].mean - ((before ?: return null) + after) / 2
    }

    val warming get() = table && step == CalibrationStep.SETUP && warmups < 2
    val checking get() = table && step == CalibrationStep.EMPTY && baseline != null
    val target get() = if (checking && !reverse) 1 else REPEATS
    val load get() = if (table && step == CalibrationStep.LOAD) loads[stats.size] else null
    val massMg get() = load?.massMg ?: if (table || step == CalibrationStep.EMPTY) 0L else coin.mg * count
    val role get() = when {
        warming -> "warmup"
        step == CalibrationStep.SETUP -> "tare"
        checking -> "zero_check"
        step == CalibrationStep.EMPTY -> "baseline"
        else -> "load"
    }

    fun accepted(id: String, rms: Double): Calibration {
        check(step == CalibrationStep.EMPTY || step == CalibrationStep.LOAD)
        val next = readings + rms
        val updated = copy(ids = ids + id, readings = next)
        if (next.size < target) return updated
        if (checking) {
            val checked = stats.dropLast(1) + stats.last().copy(zero = next.average())
            return updated.copy(stats = checked, readings = emptyList(),
                step = if (checked.size == loads.size) CalibrationStep.COMPLETE else CalibrationStep.LOAD)
        }
        if (table) {
            val mean = next.average()
            if (step == CalibrationStep.EMPTY) return updated.copy(
                step = CalibrationStep.LOAD, baseline = mean, readings = emptyList(),
            )
            val variance = next.sumOf { (it - mean) * (it - mean) } / (next.size - 1)
            return updated.copy(step = CalibrationStep.EMPTY, readings = emptyList(),
                stats = stats + LoadStats(mean, kotlin.math.sqrt(variance)))
        }
        return if (step == CalibrationStep.EMPTY)
            updated.copy(step = CalibrationStep.LOAD, readings = emptyList())
        else updated.copy(step = CalibrationStep.COMPLETE)
    }
}
