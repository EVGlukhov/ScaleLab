package com.evglukhov.scalelab.experiment

import android.os.SystemClock
import com.evglukhov.scalelab.sensors.Cadence
import com.evglukhov.scalelab.sensors.CadenceStats
import com.evglukhov.scalelab.sensors.MotionRecorder
import com.evglukhov.scalelab.sensors.MotionSample
import com.evglukhov.scalelab.vibration.VibrationController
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

/**
 * Управляет последовательностью эксперимента: отсчёт, фон, импульс вибрации, затухание.
 * Единица эксперимента — одно размещение предмета, три цикла внутри него не считаются
 * независимыми установками.
 */
class ExperimentRunner(
    private val recorder: MotionRecorder,
    private val vibration: VibrationController,
    private val clock: () -> Long = { SystemClock.elapsedRealtimeNanos() },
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

        val events = ArrayList<TrialEvent>()
        var cancelled = false
        var failure: FailureReason? = null

        try {
            // Обратный отсчёт: запись ещё не идёт, пользователь убирает руки.
            for (sec in config.countdownSec downTo 1) {
                onProgress(TrialProgress(TrialPhase.COUNTDOWN, phaseElapsedMs = (config.countdownSec - sec) * 1_000L, phaseDurationMs = config.countdownSec * 1_000L))
                delay(1_000L)
            }

            if (!recorder.start()) {
                return RunOutput(emptyList(), events, Cadence.compute(emptyList()), failure = FailureReason.NO_DATA)
            }

            repeat(config.cycles) { index ->
                val cycle = index + 1

                recorder.setPhase(RecordingPhase.BASELINE)
                events += TrialEvent(clock(), "BASELINE_START")
                awaitPhase(TrialPhase.BASELINE, cycle, config.cycles, config.baselineMs, onProgress)

                recorder.setPhase(RecordingPhase.PULSE)
                val pulseStartNs = clock()
                events += TrialEvent(pulseStartNs, "VIBRATION_START", config.vibrationAmplitude, config.pulseMs)
                vibration.pulse(config.pulseMs, config.vibrationAmplitude)
                awaitPhase(TrialPhase.PULSE, cycle, config.cycles, config.pulseMs, onProgress)
                val pulseEndNs = clock()
                events += TrialEvent(pulseEndNs, "VIBRATION_END", config.vibrationAmplitude, (pulseEndNs - pulseStartNs) / 1_000_000)

                recorder.setPhase(RecordingPhase.DECAY)
                events += TrialEvent(pulseEndNs, "DECAY_START")
                awaitPhase(TrialPhase.DECAY, cycle, config.cycles, config.decayMs, onProgress)
            }
        } catch (_: CancellationException) {
            cancelled = true
            failure = FailureReason.CANCELLED
        } finally {
            vibration.stop()
            recorder.stop()
        }

        val samples = recorder.samples()
        if (!cancelled && samples.isEmpty()) {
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
    ): List<MotionSample> {
        if (!recorder.isSupported) return emptyList()
        recorder.setPhase(RecordingPhase.BASELINE)
        if (!recorder.start()) return emptyList()
        try {
            val start = SystemClock.uptimeMillis()
            while (true) {
                val elapsed = SystemClock.uptimeMillis() - start
                onProgress(elapsed.coerceAtMost(durationMs))
                if (elapsed >= durationMs) break
                delay(50L)
            }
        } catch (_: CancellationException) {
            // Возвращаем то, что успели записать.
        } finally {
            recorder.stop()
        }
        return recorder.samples()
    }

    private suspend fun awaitPhase(
        phase: TrialPhase,
        cycle: Int,
        cycles: Int,
        durationMs: Long,
        onProgress: (TrialProgress) -> Unit,
    ) {
        val start = SystemClock.uptimeMillis()
        while (true) {
            val elapsed = SystemClock.uptimeMillis() - start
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
