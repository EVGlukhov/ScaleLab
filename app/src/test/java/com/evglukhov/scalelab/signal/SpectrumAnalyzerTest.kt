package com.evglukhov.scalelab.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SpectrumAnalyzerTest {

    private val sampleRate = 100.0

    @Test
    fun `синусоида известной частоты даёт пик на этой частоте`() {
        val frequency = 10.0
        val amplitude = 1.0
        val signal = DoubleArray(400) { i ->
            amplitude * sin(2.0 * PI * frequency * i / sampleRate)
        }

        val spectrum = SpectrumAnalyzer.amplitudeSpectrum(signal, sampleRate)
        val peakHz = SpectrumAnalyzer.peakFrequency(spectrum, minHz = 1.0)

        assertEquals(frequency, peakHz, 0.5)
        val peakAmplitude = spectrum.amplitudes[spectrum.frequenciesHz.indexOfFirst { it == peakHz }]
        assertEquals(amplitude, peakAmplitude, 0.05)
    }

    @Test
    fun `постоянный сигнал после удаления среднего не даёт энергии`() {
        val signal = DoubleArray(256) { 9.81 }
        val spectrum = SpectrumAnalyzer.amplitudeSpectrum(signal, sampleRate)

        val maxAmplitude = spectrum.amplitudes.maxOrNull() ?: 0.0
        assertTrue("Ожидался нулевой спектр, получено $maxAmplitude", maxAmplitude < 1e-6)
    }

    @Test
    fun `шум даёт ненулевую энергию и не сосредоточен в одной частоте`() {
        val random = Random(42)
        val signal = DoubleArray(512) { random.nextDouble(-1.0, 1.0) }
        val spectrum = SpectrumAnalyzer.amplitudeSpectrum(signal, sampleRate)

        val energy = spectrum.amplitudes.sumOf { it * it }
        assertTrue("Энергия шума должна быть положительной", energy > 0.0)

        val peak = spectrum.amplitudes.maxOrNull() ?: 0.0
        val total = spectrum.amplitudes.sum()
        assertTrue("Пик шума не должен содержать большую часть амплитуд", peak < total * 0.5)
    }

    @Test
    fun `затухающее колебание сохраняет частоту`() {
        val frequency = 12.0
        val signal = DoubleArray(400) { i ->
            val t = i / sampleRate
            exp(-2.0 * t) * sin(2.0 * PI * frequency * t)
        }
        val spectrum = SpectrumAnalyzer.amplitudeSpectrum(signal, sampleRate)
        val peakHz = SpectrumAnalyzer.peakFrequency(spectrum, minHz = 1.0)

        assertEquals(frequency, peakHz, 1.0)
    }

    @Test
    fun `сигнал с пропуском в середине обрабатывается по непрерывному сегменту`() {
        val frequency = 10.0
        val values = ArrayList<Double>()
        val times = ArrayList<Double>()
        for (i in 0 until 200) {
            times.add(i / sampleRate)
            values.add(sin(2.0 * PI * frequency * i / sampleRate))
        }
        // Пропуск 0.5 с.
        for (i in 250 until 450) {
            times.add(i / sampleRate)
            values.add(sin(2.0 * PI * frequency * i / sampleRate))
        }

        val segment = Resampler.longestUniformSegment(
            times.toDoubleArray(),
            values.toDoubleArray(),
            gapThresholdSec = 0.05,
            rateHz = sampleRate,
        )
        val spectrum = SpectrumAnalyzer.amplitudeSpectrum(segment, sampleRate)
        val peakHz = SpectrumAnalyzer.peakFrequency(spectrum, minHz = 1.0)

        assertEquals(frequency, peakHz, 0.5)
    }

    @Test
    fun `разрыв не заполняется искусственно`() {
        val times = doubleArrayOf(0.0, 0.01, 0.02, 1.0, 1.01, 1.02, 1.03)
        val values = doubleArrayOf(0.0, 0.1, 0.2, 1.0, 1.1, 1.2, 1.3)

        val segment = Resampler.longestUniformSegment(times, values, gapThresholdSec = 0.05, rateHz = 100.0)

        // Длиннейший сегмент — второй (4 точки, 0.03 с), а не вся запись с интерполяцией через разрыв.
        assertEquals(4, segment.size)
        assertEquals(1.0, segment.first(), 1e-9)
        assertEquals(1.3, segment.last(), 1e-9)
    }

    @Test
    fun `nextPowerOfTwo возвращает ближайшую степень двойки`() {
        assertEquals(1, SpectrumAnalyzer.nextPowerOfTwo(1))
        assertEquals(8, SpectrumAnalyzer.nextPowerOfTwo(5))
        assertEquals(16, SpectrumAnalyzer.nextPowerOfTwo(16))
    }
}
