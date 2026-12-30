package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.sensors.CadenceStats
import kotlin.math.abs

enum class QualityFlag(val label: String) {
    OK("OK"),
    NO_DATA("NO_DATA"),
    TOO_FEW_SAMPLES("TOO_FEW_SAMPLES"),
    LARGE_GAPS("LARGE_GAPS"),
    CLIPPED("CLIPPED"),
    UNSTABLE_BASELINE("UNSTABLE_BASELINE"),
    DRIFT("DRIFT"),
    INTERRUPTED("INTERRUPTED"),
    ;

    companion object {
        fun fromLabel(label: String): QualityFlag = entries.firstOrNull { it.label == label } ?: NO_DATA
    }
}

data class QualityResult(
    val ok: Boolean,
    val flag: QualityFlag,
    val reason: String?,
)

/**
 * Контроль качества записи. Пороги заданы константами: их следует настраивать
 * на тренировочных сериях и фиксировать до финальной проверки.
 */
object QualityCheck {

    /** Минимум отсчётов для оценки (около 2 секунд на 50 Гц). */
    const val MIN_SAMPLES = 100

    /** Допустимый разрыв между событиями датчика, мс. */
    const val MAX_GAP_MS = 150.0

    /** Допустимая доля разрывов от числа интервалов. */
    const val MAX_GAP_FRACTION = 0.02

    /** Предельное стандартное отклонение модуля ускорения в фазе фона, м/с². */
    const val BASELINE_STD_LIMIT = 0.35

    /** Доля от максимального диапазона датчика, считающаяся клиппингом. */
    const val CLIP_FRACTION = 0.98

    /** Предельный дрейф нуля к концу записи, м/с². */
    const val DRIFT_LIMIT = 0.4

    fun check(
        features: ChannelFeatures?,
        cadence: CadenceStats,
        maxRange: Float,
    ): QualityResult {
        if (features == null) {
            return QualityResult(false, QualityFlag.NO_DATA, "Нет данных акселерометра в фазах импульса и затухания")
        }
        if (features.sampleCount < MIN_SAMPLES) {
            return QualityResult(
                false,
                QualityFlag.TOO_FEW_SAMPLES,
                "Слишком мало отсчётов: ${features.sampleCount} из ${MIN_SAMPLES} минимальных",
            )
        }
        val intervalCount = (cadence.sampleCount - 1).coerceAtLeast(1)
        val gapFraction = cadence.gapCount.toDouble() / intervalCount
        if (cadence.maxGapMs > MAX_GAP_MS || gapFraction > MAX_GAP_FRACTION) {
            return QualityResult(
                false,
                QualityFlag.LARGE_GAPS,
                "Пропуски данных: самый длинный разрыв ${"%.0f".format(cadence.maxGapMs)} мс",
            )
        }
        if (maxRange > 0f && features.maxRawMagnitude >= maxRange * CLIP_FRACTION) {
            return QualityResult(
                false,
                QualityFlag.CLIPPED,
                "Датчик достиг предела диапазона: запись искажена",
            )
        }
        if (features.baselineStd > BASELINE_STD_LIMIT) {
            return QualityResult(
                false,
                QualityFlag.UNSTABLE_BASELINE,
                "Телефон сдвинулся или экрана касались. Уберите предмет и повторите обнуление",
            )
        }
        if (abs(features.baselineDrift) > DRIFT_LIMIT) {
            return QualityResult(
                false,
                QualityFlag.DRIFT,
                "Нулевой уровень изменился к концу записи. Проверьте неподвижность и повторите",
            )
        }
        return QualityResult(true, QualityFlag.OK, null)
    }
}
