package com.evglukhov.scalelab.experiment

import android.os.SystemClock
import com.evglukhov.scalelab.sensors.Cadence
import com.evglukhov.scalelab.sensors.CadenceStats
import com.evglukhov.scalelab.sensors.MotionSample
import com.evglukhov.scalelab.sensors.MotionSource
import com.evglukhov.scalelab.vibration.VibrationOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Событие хронологии запуска: команда вибрации, границы фаз. */
data class TrialEvent(
    val timestampNs: Long,
    val event: String,
    val amplitude: Int? = null,
    val durationMs: Long? = null,
)

data class RunOutput(
    val samples: List<MotionSample>,
    val events: List<TrialEvent>,
    val cadence: CadenceStats,
    val cancelled: Boolean = false,
    val failure: FailureReason? = null,
)

/** Результат записи покоя: отсчёты и признак того, что запись прервали. */
data class QuietRecord(
    val samples: List<MotionSample>,
    val cancelled: Boolean,
)

/**
 * Управляет последовательностью эксперимента: отсчёт, фон, импульс вибрации, затухание.
 * Единица эксперимента — одно размещение предмета, три цикла внутри него не считаются
 * независимыми установками.
 */
class ExperimentRunner(
    private val recorder: MotionSource,
    private val vibration: VibrationOutput,
    private val clockNs: () -> Long = { SystemClock.elapsedRealtimeNanos() },
    private val uptimeMs: () -> Long = { SystemClock.uptimeMillis() },
) {

    /** Запуск полного цикла. При отмене корутины возвращает собранные данные с признаком отмены. */
    suspend fun run(
        config: TrialConfig,
        onProgress: (TrialProgress) -> Unit,
    ): RunOutput {
        if (!recorder.isSupported) {
            return RunOutput(emptyList(), emptyList(), Cadence.compute(emptyList()), failure = FailureReason.NO_ACCELEROMETER)
        }
        if (!vibration.isSupported) {
            return RunOutput(emptyList(), emptyList(), Cadence.compute(emptyList()), failure = FailureReason.VIBRATION_UNSUPPORTED)
        }

        // Буфер очищается до обратного отсчёта: отмена на отсчёте не должна вернуть
        // данные предыдущей установки.
        recorder.clear()
        val events = ArrayList<TrialEvent>()
        var cancelled = false
        var recordingStarted = false
        var failure: FailureReason? = null

        try {
            // Обратный отсчёт: запись ещё не идёт, пользователь убирает руки.
            for (sec in config.countdownSec downTo 1) {
                onProgress(
                    TrialProgress(
                        TrialPhase.COUNTDOWN,
                        phaseElapsedMs = (config.countdownSec - sec) * 1_000L,
                        phaseDurationMs = config.countdownSec * 1_000L,
                    ),
                )
                delay(1_000L)
            }

            recorder.setPhase(RecordingPhase.BASELINE)
            if (!recorder.start()) {
                return RunOutput(emptyList(), events, Cadence.compute(emptyList()), failure = FailureReason.NO_DATA)
            }
            recordingStarted = true

            for (index in 0 until config.cycles) {
                val cycle = index + 1

                if (index > 0) recorder.setPhase(RecordingPhase.BASELINE)
                events += TrialEvent(clockNs(), "BASELINE_START")
                awaitPhase(TrialPhase.BASELINE, cycle, config.cycles, config.baselineMs, onProgress)

                recorder.setPhase(RecordingPhase.PULSE)
                val pulseStartNs = clockNs()
                if (!vibration.pulse(config.pulseMs, config.vibrationAmplitude)) {
                    events += TrialEvent(pulseStartNs, "VIBRATION_FAILED")
                    failure = FailureReason.VIBRATION_FAILED
                    break
                }
                events += TrialEvent(pulseStartNs, "VIBRATION_START", config.vibrationAmplitude, config.pulseMs)
                awaitPhase(TrialPhase.PULSE, cycle, config.cycles, config.pulseMs, onProgress)
                val pulseEndNs = clockNs()
                events += TrialEvent(
                    pulseEndNs,
                    "VIBRATION_END",
                    config.vibrationAmplitude,
                    (pulseEndNs - pulseStartNs) / 1_000_000,
                )

                recorder.setPhase(RecordingPhase.DECAY)
                events += TrialEvent(pulseEndNs, "DECAY_START")
                awaitPhase(TrialPhase.DECAY, cycle, config.cycles, config.decayMs, onProgress)
            }
        } catch (_: CancellationException) {
            cancelled = true
            failure = FailureReason.CANCELLED
        } finally {
            vibration.stop()
            if (recordingStarted) recorder.stop()
        }

        // Если запись не начиналась (отмена на отсчёте), данные не берём вовсе.
        val samples = if (recordingStarted) recorder.samples() else emptyList()
        if (failure == null && !cancelled && samples.isEmpty()) {
            failure = FailureReason.NO_DATA
        }
        return RunOutput(
            samples = samples,
            events = events,
            cadence = Cadence.compute(samples.map { it.timestampNs }),
            cancelled = cancelled,
            failure = failure,
        )
    }

    /** Запись покоя заданной длительности (тара или диагностика частоты). */
    suspend fun recordQuiet(
        durationMs: Long,
        onProgress: (Long) -> Unit = {},
    ): QuietRecord {
        if (!recorder.isSupported) return QuietRecord(emptyList(), cancelled = false)
        recorder.clear()
        recorder.setPhase(RecordingPhase.BASELINE)
        if (!recorder.start()) return QuietRecord(emptyList(), cancelled = false)
        var cancelled = false
        try {
            val start = uptimeMs()
            while (true) {
                val elapsed = uptimeMs() - start
                onProgress(elapsed.coerceAtMost(durationMs))
                if (elapsed >= durationMs) break
                delay(minOf(50L, durationMs - elapsed))
            }
        } catch (_: CancellationException) {
            cancelled = true
        } finally {
            recorder.stop()
        }
        return QuietRecord(recorder.samples(), cancelled)
    }

    private suspend fun awaitPhase(
        phase: TrialPhase,
        cycle: Int,
        cycles: Int,
        durationMs: Long,
        onProgress: (TrialProgress) -> Unit,
    ) {
        val start = uptimeMs()
        while (true) {
            val elapsed = uptimeMs() - start
            onProgress(
                TrialProgress(
                    phase = phase,
                    cycle = cycle,
                    cycles = cycles,
                    phaseElapsedMs = elapsed.coerceAtMost(durationMs),
                    phaseDurationMs = durationMs,
                ),
            )
            if (elapsed >= durationMs) break
            delay(minOf(50L, durationMs - elapsed))
        }
    }
}
