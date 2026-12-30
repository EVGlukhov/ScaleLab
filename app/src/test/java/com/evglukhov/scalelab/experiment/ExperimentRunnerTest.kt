package com.evglukhov.scalelab.experiment

import com.evglukhov.scalelab.sensors.MotionSample
import com.evglukhov.scalelab.sensors.MotionSource
import com.evglukhov.scalelab.vibration.VibrationOutput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentRunnerTest {

    @Test
    fun `многоцикловый запуск проходит фазы по порядку и подаёт импульсы`() = runBlocking {
        val recorder = FakeMotionSource()
        val vibration = FakeVibration()
        val runner = runner(recorder, vibration)
        val config = TrialConfig(countdownSec = 0, baselineMs = 20, pulseMs = 10, decayMs = 20, cycles = 3)

        val output = runner.run(config) {}

        assertFalse(output.cancelled)
        assertNull(output.failure)
        assertEquals(3, vibration.pulses.size)
        assertEquals(
            listOf(
                RecordingPhase.BASELINE, RecordingPhase.PULSE, RecordingPhase.DECAY,
                RecordingPhase.BASELINE, RecordingPhase.PULSE, RecordingPhase.DECAY,
                RecordingPhase.BASELINE, RecordingPhase.PULSE, RecordingPhase.DECAY,
            ),
            recorder.phasesRecorded(),
        )
        assertEquals(3, output.events.count { it.event == "VIBRATION_START" })
        assertEquals(3, output.events.count { it.event == "VIBRATION_END" })
        assertEquals(3, output.events.count { it.event == "DECAY_START" })
        // Метки команд вибрации идут по возрастанию — по ним считается задержка в каждом цикле.
        val starts = output.events.filter { it.event == "VIBRATION_START" }.map { it.timestampNs }
        assertEquals(starts.sorted(), starts)
        assertTrue(output.samples.isNotEmpty())
        assertTrue("Запись должна быть остановлена", recorder.stopped)
        assertTrue("Вибрация должна быть остановлена", vibration.stopCount >= 1)
    }

    @Test
    fun `отмена на обратном отсчёте не возвращает данные прошлой установки`() = runBlocking {
        val recorder = FakeMotionSource()
        recorder.preloadOldSamples()
        val vibration = FakeVibration()
        val runner = runner(recorder, vibration)
        val config = TrialConfig(countdownSec = 1, baselineMs = 20, pulseMs = 10, decayMs = 20, cycles = 1)

        var output: RunOutput? = null
        val job = launch { output = runner.run(config) {} }
        delay(50)
        job.cancel()
        job.join()

        val result = output
        assertNotNull(result)
        assertTrue(result!!.cancelled)
        assertEquals(FailureReason.CANCELLED, result.failure)
        assertTrue("Старые данные не должны попасть в результат", result.samples.isEmpty())
        assertTrue("Запись не должна начинаться на отсчёте", !recorder.started)
        assertTrue(result.events.isEmpty())
    }

    @Test
    fun `отмена во время записи возвращает только новые данные`() = runBlocking {
        val recorder = FakeMotionSource()
        recorder.preloadOldSamples()
        val vibration = FakeVibration()
        val runner = runner(recorder, vibration)
        val config = TrialConfig(countdownSec = 0, baselineMs = 500, pulseMs = 500, decayMs = 500, cycles = 1)

        var output: RunOutput? = null
        val job = launch { output = runner.run(config) {} }
        delay(60)
        job.cancel()
        job.join()

        val result = output!!
        assertTrue(result.cancelled)
        assertTrue("Буфер очищен перед записью: старых отсчётов нет", result.samples.none { it.timestampNs == 1L })
        assertTrue(result.samples.isNotEmpty())
        assertTrue(recorder.stopped)
    }

    @Test
    fun `запись покоя возвращает отсчёты`() = runBlocking {
        val recorder = FakeMotionSource()
        val runner = runner(recorder, FakeVibration())

        val record = runner.recordQuiet(30)

        assertFalse(record.cancelled)
        assertTrue(record.samples.isNotEmpty())
        assertTrue(recorder.stopped)
    }

    @Test
    fun `прерванное обнуление помечается как отменённое`() = runBlocking {
        val recorder = FakeMotionSource()
        recorder.preloadOldSamples()
        val runner = runner(recorder, FakeVibration())

        var record: QuietRecord? = null
        val job = launch { record = runner.recordQuiet(5_000) }
        delay(60)
        job.cancel()
        job.join()

        val result = record
        assertNotNull(result)
        assertTrue(result!!.cancelled)
        assertTrue("Старые данные не должны попасть в тару", result.samples.none { it.timestampNs == 1L })
    }

    private fun runner(recorder: FakeMotionSource, vibration: FakeVibration): ExperimentRunner =
        ExperimentRunner(
            recorder = recorder,
            vibration = vibration,
            clockNs = { System.nanoTime() },
            uptimeMs = { System.nanoTime() / 1_000_000 },
        )

    private class FakeMotionSource : MotionSource {
        override val isSupported: Boolean = true
        override val maxRange: Float = 78.4f

        private val samples = ArrayList<MotionSample>()
        private val phases = ArrayList<RecordingPhase>()
        private var timestamp = 0L

        var started = false
        var stopped = false

        override fun start(rate: Int): Boolean {
            started = true
            stopped = false
            addSample(RecordingPhase.BASELINE)
            return true
        }

        override fun stop() {
            stopped = true
        }

        override fun setPhase(phase: RecordingPhase) {
            phases += phase
            addSample(phase)
        }

        override fun clear() {
            samples.clear()
            phases.clear()
            started = false
        }

        override fun samples(): List<MotionSample> = samples.toList()

        override fun latest(count: Int): List<MotionSample> = samples.takeLast(count)

        override fun droppedCount(): Int = 0

        fun phasesRecorded(): List<RecordingPhase> = phases.toList()

        fun preloadOldSamples() {
            samples.add(MotionSample(1L, 1f, 1f, 1f, RecordingPhase.BASELINE))
            samples.add(MotionSample(2L, 1f, 1f, 1f, RecordingPhase.BASELINE))
        }

        private fun addSample(phase: RecordingPhase) {
            timestamp += 10_000_000L
            samples.add(MotionSample(timestamp, 0f, 0f, 9.81f, phase))
        }
    }

    @Test
    fun failedPulseStopsSeries() = runBlocking {
        val motor = FakeVibration(accepted = false)
        val output = runner(FakeMotionSource(), motor).run(
            TrialConfig(countdownSec = 0, baselineMs = 10),
        ) {}
        assertEquals(FailureReason.VIBRATION_FAILED, output.failure)
        assertEquals(1, motor.pulses.size)
        assertEquals("VIBRATION_FAILED", output.events.last().event)
        assertEquals(0, output.events.count { it.event == "VIBRATION_START" })
        assertEquals(1, motor.stopCount)
    }

    private class FakeVibration(private val accepted: Boolean = true) : VibrationOutput {
        override val isSupported: Boolean = true
        override val hasAmplitudeControl: Boolean = true

        val pulses = ArrayList<Pair<Long, Int>>()
        var stopCount = 0

        override fun pulse(durationMs: Long, amplitude: Int): Boolean {
            pulses += durationMs to amplitude
            return accepted
        }

        override fun stop() {
            stopCount++
        }
    }
}
