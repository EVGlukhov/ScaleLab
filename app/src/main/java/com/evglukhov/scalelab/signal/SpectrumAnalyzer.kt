package com.evglukhov.scalelab.signal

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Спектральный анализ: удаление постоянной составляющей, окно Ханна, FFT radix-2. */
object SpectrumAnalyzer {

    data class Spectrum(
        val frequenciesHz: DoubleArray,
        val amplitudes: DoubleArray,
        val sampleRateHz: Double,
    ) {
        val binHz: Double get() = if (frequenciesHz.size > 1) frequenciesHz[1] - frequenciesHz[0] else 0.0
    }

    fun hannWindow(n: Int): DoubleArray = DoubleArray(n) { i ->
        if (n <= 1) 1.0 else 0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))
    }

    /** Вычитает среднее значение. */
    fun detrend(signal: DoubleArray): DoubleArray {
        if (signal.isEmpty()) return DoubleArray(0)
        val mean = signal.sum() / signal.size
        return DoubleArray(signal.size) { signal[it] - mean }
    }

    fun nextPowerOfTwo(n: Int): Int {
        if (n <= 1) return 1
        var p = 1
        while (p < n) p = p shl 1
        return p
    }

    /** Преобразование Фурье на месте; длина должна быть степенью двойки. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n == im.size) { "Массивы re и im должны быть одной длины" }
        require(n > 0 && n and (n - 1) == 0) { "Длина FFT должна быть степенью двойки" }

        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wRe = cos(angle)
            val wIm = sin(angle)
            val half = len / 2
            var i = 0
            while (i < n) {
                var curRe = 1.0
                var curIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * curRe - im[i + k + half] * curIm
                    val vIm = re[i + k + half] * curIm + im[i + k + half] * curRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Амплитудный спектр: амплитуда синусоиды [amplitude] на частоте [frequency] даёт пик ~[amplitude].
     * Если длина сигнала не степень двойки, он дополняется нулями, а нормировка считается по исходной длине.
     */
    fun amplitudeSpectrum(
        signal: DoubleArray,
        sampleRateHz: Double,
        removeMean: Boolean = true,
        applyWindow: Boolean = true,
    ): Spectrum {
        if (signal.size < 2 || sampleRateHz <= 0.0) {
            return Spectrum(DoubleArray(0), DoubleArray(0), sampleRateHz)
        }
        val original = if (removeMean) detrend(signal) else signal.copyOf()
        val window = if (applyWindow) hannWindow(original.size) else DoubleArray(original.size) { 1.0 }
        var windowSum = 0.0
        for (w in window) windowSum += w
        val windowMean = windowSum / original.size
        val n = nextPowerOfTwo(original.size)
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in original.indices) {
            re[i] = original[i] * window[i]
        }
        fft(re, im)
        val bins = n / 2 + 1
        val frequencies = DoubleArray(bins) { it * sampleRateHz / n }
        val amplitudes = DoubleArray(bins) { k ->
            val magnitude = sqrt(re[k] * re[k] + im[k] * im[k])
            val scale = 2.0 / (original.size * windowMean)
            if (k == 0 || k == n / 2) magnitude / (original.size * windowMean) else magnitude * scale
        }
        return Spectrum(frequencies, amplitudes, sampleRateHz)
    }

    /** Частота наибольшего пика в диапазоне [minHz, maxHz]. */
    fun peakFrequency(spectrum: Spectrum, minHz: Double = 0.0, maxHz: Double = Double.MAX_VALUE): Double {
        var best = -1.0
        var bestHz = 0.0
        for (i in spectrum.frequenciesHz.indices) {
            val f = spectrum.frequenciesHz[i]
            if (f < minHz || f > maxHz) continue
            val a = spectrum.amplitudes[i]
            if (a > best) {
                best = a
                bestHz = f
            }
        }
        return bestHz
    }
}
