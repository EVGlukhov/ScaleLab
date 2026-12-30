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
        val starts = listOf(pulseStartNs(samples))
        val first = FeatureExtractor.extract(samples, starts)
        val second = FeatureExtractor.extract(samples, starts)

        assertEquals(first, second)
    }

    @Test
    fun `отклик на импульс превышает фон и находится на частоте возбуждения`() {
        val samples = syntheticTrial(seed = 1)
        val features = FeatureExtractor.extract(samples, listOf(pulseStartNs(samples)))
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
        val features = FeatureExtractor.extract(samples, listOf(1_000_000_000L))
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

    @Test
    fun `каждый цикл анализируется отдельно и оценивается повторяемость`() {
        val frequencies = listOf(8.0, 12.0, 10.0)
        val amplitudes = listOf(0.3, 0.5, 0.7)
        val (samples, starts) = syntheticCycles(frequencies, amplitudes)

        val features = FeatureExtractor.extract(samples, starts)
        assertNotNull(features)
        features!!

        // Спектр считается внутри каждого цикла: три разные частоты не смешиваются в один спектр.
        assertEquals(3, features.cycles.size)
        frequencies.forEachIndexed { i, expected ->
            assertEquals("Цикл ${i + 1}", expected, features.cycles[i].peakHz, 1.5)
        }
        // Агрегат — среднее по циклам.
        assertEquals(frequencies.average(), features.peakHz, 1.0)
        // Разброс между циклами виден и положителен.
        assertEquals(3, features.repeatability.cycleCount)
        val peaks = features.cycles.map { it.peak }
        val mean = peaks.average()
        val variance = peaks.map { (it - mean) * (it - mean) }.average()
        assertEquals(kotlin.math.sqrt(variance), features.repeatability.peakStd, 1e-10)
        assertTrue("Разброс пиковой частоты должен быть положительным", features.repeatability.peakHzStd > 0.5)
        assertTrue("Разброс RMS импульса должен быть положительным", features.repeatability.pulseRmsStd > 0.05)
        assertTrue("Коэффициент вариации RMS положителен", features.repeatability.pulseRmsCv > 0.0)
        // Затухание и задержка отклика считаются в пределах своего цикла.
        assertTrue(features.cycles.all { it.decayRatePerSec > 0.0 })
        assertTrue(features.cycles.all { it.onsetOffsetMs != null && it.onsetOffsetMs!! in 0.0..60.0 })
    }

    @Test
    fun `запись, оборванная после первого цикла, даёт один цикл`() {
        val (samples, starts) = syntheticCycles(listOf(10.0, 10.0), listOf(0.5, 0.5))
        // 100 фона + 40 импульса + 160 затухания = ровно один полный цикл.
        val partial = samples.take(300)

        val features = FeatureExtractor.extract(partial, starts.take(1))
        assertNotNull(features)
        assertEquals(1, features!!.cycles.size)
        assertEquals(1, features.repeatability.cycleCount)
        // По одному циклу разброс не определяется.
        assertEquals(0.0, features.repeatability.pulseRmsStd, 1e-12)
    }

    /** Несколько циклов подряд: у каждого свои частота и амплитуда возбуждения. */
    private fun syntheticCycles(
        frequencies: List<Double>,
        amplitudes: List<Double>,
    ): Pair<List<MotionSample>, List<Long>> {
        val samples = ArrayList<MotionSample>()
        val starts = ArrayList<Long>()
        var tNs = 0L
        val step = (1_000_000_000.0 / sampleRate).toLong()

        frequencies.forEachIndexed { index, frequency ->
            val amplitude = amplitudes[index]
            repeat(100) {
                samples.add(MotionSample(tNs, 0f, 0f, gravity, RecordingPhase.BASELINE))
                tNs += step
            }
            starts.add(tNs)
            repeat(40) { i ->
                val t = i / sampleRate
                val signal = amplitude * sin(2.0 * PI * frequency * t)
                samples.add(MotionSample(tNs, 0f, 0f, (gravity + signal).toFloat(), RecordingPhase.PULSE))
                tNs += step
            }
            repeat(160) { i ->
                val t = i / sampleRate
                val signal = amplitude * exp(-3.0 * t) * sin(2.0 * PI * frequency * t)
                samples.add(MotionSample(tNs, 0f, 0f, (gravity + signal).toFloat(), RecordingPhase.DECAY))
                tNs += step
            }
        }
        return samples to starts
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
