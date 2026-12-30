package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.sensors.CadenceStats
import com.evglukhov.scalelab.experiment.TrialConfig
import kotlin.math.abs

enum class QualityFlag(val label: String) {
    OK("OK"),
    NO_DATA("NO_DATA"),
    TOO_FEW_SAMPLES("TOO_FEW_SAMPLES"),
    LARGE_GAPS("LARGE_GAPS"),
    CLIPPED("CLIPPED"),
    UNSTABLE_BASELINE("UNSTABLE_BASELINE"),
    DRIFT("DRIFT"),
    NO_RESPONSE("NO_RESPONSE"),
    INCOMPLETE_CYCLES("INCOMPLETE_CYCLES"),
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

    /** Минимальное превышение RMS импульса над фоном, при котором отклик считается обнаруженным. */
    const val MIN_RESPONSE_RATIO = 2.0

    /** Абсолютный минимум RMS импульса для обнаружения отклика, м/с². */
    const val MIN_RESPONSE_ABS = 0.02

    fun check(
        features: ChannelFeatures?,
        cadence: CadenceStats,
        maxRange: Float,
        expectedCycles: Int = 0,
        config: TrialConfig? = null,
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
        // Клиппинг проверяется по каждой оси отдельно: модуль может быть в норме,
        // когда одна из осей уже упёрлась в предел диапазона.
        val axisMax = maxOf(features.maxAbsAx, features.maxAbsAy, features.maxAbsAz)
        if (maxRange > 0f && axisMax >= maxRange * CLIP_FRACTION) {
            return QualityResult(
                false,
                QualityFlag.CLIPPED,
                "Ось акселерометра достигла предела диапазона (%.2f из %.2f м/с²): запись искажена"
                    .format(axisMax, maxRange.toDouble()),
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
        val responseThreshold = maxOf(MIN_RESPONSE_ABS, MIN_RESPONSE_RATIO * features.baselineRms)
        if (features.pulseRms < responseThreshold) {
            return QualityResult(
                false,
                QualityFlag.NO_RESPONSE,
                "Отклик на вибрацию не обнаружен (RMS импульса %.4f м/с²). Проверьте вибромотор и положение предмета"
                    .format(features.pulseRms),
            )
        }
        val required = config?.cycles ?: expectedCycles
        if (required > 0 && features.cycles.size != required) {
            return QualityResult(
                false,
                QualityFlag.INCOMPLETE_CYCLES,
                "Записано циклов: ${features.cycles.size} из $required. Повторите измерение",
            )
        }
        for (cycle in features.cycles) {
            fun reject(flag: QualityFlag, reason: String) =
                QualityResult(false, flag, "Цикл ${cycle.index}: $reason")

            // Допускаем потерю до 20% длительности на границах фаз при дискретизации.
            if (cycle.pulseSampleCount < 2 || cycle.decaySampleCount < 2 ||
                cycle.sampleCount - cycle.pulseSampleCount - cycle.decaySampleCount < 2 ||
                config != null && (cycle.baselineSpanMs < config.baselineMs * 0.8 ||
                    cycle.pulseSpanMs < config.pulseMs * 0.8 ||
                    cycle.decaySpanMs < config.decayMs * 0.8)
            ) return reject(QualityFlag.INCOMPLETE_CYCLES, "неполная запись фазы")
            if (cycle.baselineStd > BASELINE_STD_LIMIT)
                return reject(QualityFlag.UNSTABLE_BASELINE, "нестабильный фон")
            if (abs(cycle.baselineDrift) > DRIFT_LIMIT)
                return reject(QualityFlag.DRIFT, "смещение нулевого уровня")
            if (cycle.pulseRms < maxOf(MIN_RESPONSE_ABS, MIN_RESPONSE_RATIO * cycle.baselineRms))
                return reject(QualityFlag.NO_RESPONSE, "нет устойчивого отклика")
        }
        return QualityResult(true, QualityFlag.OK, null)
    }
}
