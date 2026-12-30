package com.evglukhov.scalelab.experiment

/** Фазы записи, которые попадают в motion.csv как значение колонки phase. */
enum class RecordingPhase { BASELINE, PULSE, DECAY }

/** Состояния цикла эксперимента для интерфейса. */
enum class TrialPhase { IDLE, COUNTDOWN, BASELINE, PULSE, DECAY, ANALYSIS, DONE, FAILED }

/** Текущий прогресс эксперимента для обновления интерфейса. */
data class TrialProgress(
    val phase: TrialPhase,
    val cycle: Int = 0,
    val cycles: Int = 0,
    val phaseElapsedMs: Long = 0,
    val phaseDurationMs: Long = 0,
)

/** Причина остановки эксперимента. */
enum class FailureReason(val message: String) {
    NO_ACCELEROMETER("Акселерометр недоступен на этом устройстве"),
    VIBRATION_UNSUPPORTED("Вибромотор недоступен на этом устройстве"),
    VIBRATION_FAILED("Не удалось запустить вибрацию"),
    CANCELLED("Эксперимент прерван пользователем"),
    INTERRUPTED("Приложение было свёрнуто, запуск помечен как прерванный"),
    NO_DATA("Не удалось записать данные акселерометра"),
    SAVE_FAILED("Не удалось сохранить запись на устройстве"),
    QUALITY("Запись не прошла проверку качества"),
}
