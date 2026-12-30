package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.sensors.Cadence
import com.evglukhov.scalelab.sensors.MotionSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class FeatureExtractorTest {

    private val sampleRate = 100.0
    private val gravity = 9.81f

    @Test
    fun `пустая запись не превращается в результат`() {
        assertNull(FeatureExtractor.extract(emptyList()))
        assertNull(
            FeatureExtractor.extract(
                listOf(MotionSample(0, 0f, 0f, gravity, RecordingPhase.BASELINE)),
            ),
        )
    }

    @Test
    fun `одинаковая запись даёт одинаковые признаки`() {
        val samples = syntheticTrial(seed = 7)
        val first = FeatureExtractor.extract(samples, vibrationStartNs = pulseStartNs(samples))
        val second = FeatureExtractor.extract(samples, vibrationStartNs = pulseStartNs(samples))

        assertEquals(first, second)
    }

    @Test
    fun `отклик на импульс превышает фон и находится на частоте возбуждения`() {
        val samples = syntheticTrial(seed = 1)
        val features = FeatureExtractor.extract(samples, vibrationStartNs = pulseStartNs(samples))
        assertNotNull(features)
        features!!

        assertEquals(400, features.sampleCount)
        assertTrue("ΔRMS должен быть положительным: ${features.deltaRms}", features.deltaRms > 0.2)
        assertTrue("RMS импульса должен превышать фон", features.pulseRms > features.baselineRms * 3)
        assertEquals(10.0, features.peakHz, 1.5)
        assertTrue("Пик отклика должен быть заметен", features.peak > 0.3)
        assertTrue("Энергия затухания положительна", features.decayEnergy > 0.0)
        assertTrue("Скорость затухания положительна", features.decayRatePerSec > 0.0)
        val onset = features.onsetOffsetMs
        assertNotNull("Начало отклика должно быть обнаружено", onset)
        assertTrue("Задержка отклика в пределах импульса: $onset", onset!! in 0.0..60.0)
        assertTrue("Дрейф нуля мал: ${features.baselineDrift}", kotlin.math.abs(features.baselineDrift) < 0.1)
    }

    @Test
    fun `константный сигнал даёт нулевой отклик`() {
        val samples = ArrayList<MotionSample>()
        var t = 0L
        for (phase in listOf(RecordingPhase.BASELINE, RecordingPhase.PULSE, RecordingPhase.DECAY)) {
            repeat(100) {
                samples.add(MotionSample(t, 0f, 0f, gravity, phase))
                t += 10_000_000L
            }
        }
        val features = FeatureExtractor.extract(samples, vibrationStartNs = 1_000_000_000L)
        assertNotNull(features)
        features!!

        assertEquals(0.0, features.deltaRms, 1e-9)
        assertEquals(0.0, features.peak, 1e-9)
        assertEquals(0.0, features.decayEnergy, 1e-9)
        assertNull(features.onsetOffsetMs)
        assertEquals(0.0, features.baselineDrift, 1e-9)
    }

    @Test
    fun `запись с разрывом данных отмечается в статистике интервалов`() {
        val samples = syntheticTrial(seed = 3).toMutableList()
        // Искусственный разрыв 300 мс между фоном и импульсом.
        val pulseIndex = samples.indexOfFirst { it.phase == RecordingPhase.PULSE }
        for (i in pulseIndex until samples.size) {
            samples[i] = samples[i].copy(timestampNs = samples[i].timestampNs + 300_000_000L)
        }
        val cadence = Cadence.compute(samples.map { it.timestampNs })

        assertTrue(cadence.maxGapMs > 150.0)
        assertTrue(cadence.gapCount >= 1)
        assertEquals(10.0, cadence.medianIntervalMs, 0.5)
    }

    private fun pulseStartNs(samples: List<MotionSample>): Long =
        samples.first { it.phase == RecordingPhase.PULSE }.timestampNs

    /** Синтетическая установка: 2 с фона, 0.4 с импульса 10 Гц, 1.6 с затухания. */
    private fun syntheticTrial(seed: Int): List<MotionSample> {
        val random = Random(seed)
        val samples = ArrayList<MotionSample>()
        var tNs = 0L
        val step = (1_000_000_000.0 / sampleRate).toLong()
        val pulseAmplitude = 0.5

        repeat(200) {
            val noise = (random.nextDouble() - 0.5) * 0.004
            samples.add(MotionSample(tNs, 0f, 0f, (gravity + noise).toFloat(), RecordingPhase.BASELINE))
            tNs += step
        }
        repeat(40) { i ->
            val t = i / sampleRate
            val signal = pulseAmplitude * sin(2.0 * PI * 10.0 * t)
            samples.add(MotionSample(tNs, 0f, 0f, (gravity + signal).toFloat(), RecordingPhase.PULSE))
            tNs += step
        }
        repeat(160) { i ->
            val t = i / sampleRate
            val signal = pulseAmplitude * exp(-3.0 * t) * sin(2.0 * PI * 10.0 * t)
            samples.add(MotionSample(tNs, 0f, 0f, (gravity + signal).toFloat(), RecordingPhase.DECAY))
            tNs += step
        }
        return samples
    }
}
