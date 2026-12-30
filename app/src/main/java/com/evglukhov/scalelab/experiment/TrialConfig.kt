package com.evglukhov.scalelab.experiment

/** Режим измерения: без карты или с пластиковой картой на экране. */
enum class LoadMode(val label: String) {
    WITHOUT_CARD("Без карты"),
    WITH_CARD("С картой"),
}

/** Параметры одного запуска. Длительности фаз — в миллисекундах. */
data class TrialConfig(
    val mode: LoadMode = LoadMode.WITHOUT_CARD,
    /** Проверенная контрольная масса в миллиграммах; null — масса неизвестна. */
    val referenceMassMg: Long? = null,
    val referenceUncertaintyMg: Long? = null,
    val countdownSec: Int = 3,
    val baselineMs: Long = 2_000,
    val pulseMs: Long = 400,
    val decayMs: Long = 1_600,
    val cycles: Int = 3,
    val vibrationAmplitude: Int = 128,
    val surface: String = "стол",
    val caseType: String = "без чехла",
    val position: String = "центр экрана",
) {
    val totalDurationMs: Long
        get() = countdownSec * 1_000L + cycles * (baselineMs + pulseMs + decayMs)
}
