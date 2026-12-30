package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.sensors.Cadence
import com.evglukhov.scalelab.sensors.MotionSample
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Энергия спектра в полосе частот. */
data class BandEnergy(
    val fromHz: Double,
    val toHz: Double,
    val energy: Double,
)

/** Признаки одного канала (акселерометр) для одной установки предмета. */
data class ChannelFeatures(
    val sampleCount: Int,
    val sampleRateHz: Double,
    val baselineMean: Double,
    val baselineRms: Double,
    val baselineStd: Double,
    val pulseRms: Double,
    val decayRms: Double,
    /** Максимум отклонения модуля ускорения от уровня тары в импульсе и затухании, м/с². */
    val peak: Double,
    /** Максимальный сырой модуль ускорения за запись, м/с² — для контроля клиппинга. */
    val maxRawMagnitude: Double,
    val peakHz: Double,
    val bands: List<BandEnergy>,
    /** Энергия колебаний после выключения вибромотора, м²/с⁴·с. */
    val decayEnergy: Double,
    /** Скорость затухания огибающей, 1/с. 0 — оценить не удалось. */
    val decayRatePerSec: Double,
    /** Изменение амплитуды относительно тары (импульс минус фон). */
    val deltaRms: Double,
    /** Задержка начала отклика от команды вибрации, мс. null — отклик не обнаружен. */
    val onsetOffsetMs: Double?,
    /** Дрейф нуля: изменение среднего модуля к концу записи относительно фона. */
    val baselineDrift: Double,
)

object FeatureExtractor {

    private val BAND_EDGES = doubleArrayOf(0.0, 5.0, 10.0, 20.0, 40.0, 80.0, 160.0)

    /** Минимальный шаг по времени для оценки разрывов при ресемплинге, с. */
    private const val GAP_FACTOR = Cadence.GAP_FACTOR

    fun extract(samples: List<MotionSample>, vibrationStartNs: Long? = null): ChannelFeatures? {
        if (samples.isEmpty()) return null
        val baseline = samples.filter { it.phase == RecordingPhase.BASELINE }
        val pulse = samples.filter { it.phase == RecordingPhase.PULSE }
        val decay = samples.filter { it.phase == RecordingPhase.DECAY }
        if (pulse.isEmpty() && decay.isEmpty()) return null

        val allTimestamps = samples.map { it.timestampNs }.sorted()
        val cadence = Cadence.compute(allTimestamps)
        val sampleRate = if (cadence.effectiveRateHz > 0.0) cadence.effectiveRateHz else 50.0

        val baselineMean = if (baseline.isNotEmpty()) {
            baseline.map { it.magnitude.toDouble() }.average()
        } else {
            samples.map { it.magnitude.toDouble() }.average()
        }
        val baselineStd = if (baseline.size > 1) {
            stdDev(baseline.map { it.magnitude.toDouble() }, baselineMean)
        } else {
            0.0
        }
        val baselineRms = rms(baseline.map { (it.magnitude - baselineMean).toDouble() })
        val pulseRms = rms(pulse.map { (it.magnitude - baselineMean).toDouble() })
        val decayRms = rms(decay.map { (it.magnitude - baselineMean).toDouble() })

        val response = pulse + decay
        val peak = response.maxOfOrNull { abs(it.magnitude - baselineMean).toDouble() } ?: 0.0
        val maxRaw = samples.maxOf { it.magnitude.toDouble() }

        val decayEnergy = decay.sumOf { s ->
            val c = (s.magnitude - baselineMean).toDouble()
            c * c
        } * (1.0 / sampleRate)

        val decayRate = estimateDecayRate(decay)

        val (spectrum, _) = responseSpectrum(response, sampleRate, cadence.medianIntervalMs / 1000.0)
        val peakHz = if (spectrum.amplitudes.isNotEmpty()) {
            val nyquist = sampleRate / 2.0
            SpectrumAnalyzer.peakFrequency(spectrum, minHz = max(2.0, spectrum.binHz), maxHz = nyquist * 0.95)
        } else {
            0.0
        }
        val bands = bandEnergies(spectrum)

        val threshold = max(4.0 * baselineRms, 0.05)
        val onsetOffsetMs = vibrationStartNs?.let { start ->
            response.firstOrNull { s ->
                s.timestampNs >= start && abs(s.magnitude - baselineMean) > threshold
            }?.let { s -> (s.timestampNs - start) / 1_000_000.0 }
        }

        val drift = if (decay.isNotEmpty()) {
            val tailSize = max(1, decay.size / 5)
            val tail = decay.takeLast(tailSize).map { it.magnitude.toDouble() }.average()
            tail - baselineMean
        } else {
            0.0
        }

        return ChannelFeatures(
            sampleCount = samples.size,
            sampleRateHz = sampleRate,
            baselineMean = baselineMean,
            baselineRms = baselineRms,
            baselineStd = baselineStd,
            pulseRms = pulseRms,
            decayRms = decayRms,
            peak = peak,
            maxRawMagnitude = maxRaw,
            peakHz = peakHz,
            bands = bands,
            decayEnergy = decayEnergy,
            decayRatePerSec = decayRate,
            deltaRms = pulseRms - baselineRms,
            onsetOffsetMs = onsetOffsetMs,
            baselineDrift = drift,
        )
    }

    private fun responseSpectrum(
        response: List<MotionSample>,
        sampleRateHz: Double,
        medianIntervalSec: Double,
    ): Pair<SpectrumAnalyzer.Spectrum, DoubleArray> {
        if (response.size < 4) {
            return SpectrumAnalyzer.Spectrum(DoubleArray(0), DoubleArray(0), sampleRateHz) to DoubleArray(0)
        }
        val firstNs = response.first().timestampNs
        val times = DoubleArray(response.size) { (response[it].timestampNs - firstNs) / 1_000_000_000.0 }
        val values = DoubleArray(response.size) { response[it].magnitude.toDouble() }
        val gapThreshold = if (medianIntervalSec > 0) medianIntervalSec * GAP_FACTOR * 2 else 0.2
        val uniform = Resampler.longestUniformSegment(times, values, gapThreshold, sampleRateHz)
        if (uniform.size < 4) {
            return SpectrumAnalyzer.Spectrum(DoubleArray(0), DoubleArray(0), sampleRateHz) to uniform
        }
        return SpectrumAnalyzer.amplitudeSpectrum(uniform, sampleRateHz) to uniform
    }

    private fun bandEnergies(spectrum: SpectrumAnalyzer.Spectrum): List<BandEnergy> {
        val result = ArrayList<BandEnergy>(BAND_EDGES.size - 1)
        for (i in 0 until BAND_EDGES.size - 1) {
            val from = BAND_EDGES[i]
            val to = BAND_EDGES[i + 1]
            var energy = 0.0
            for (k in spectrum.frequenciesHz.indices) {
                val f = spectrum.frequenciesHz[k]
                if (f >= from && f < to) {
                    val a = spectrum.amplitudes[k]
                    energy += a * a
                }
            }
            result += BandEnergy(from, to, energy)
        }
        return result
    }

    private fun estimateDecayRate(decay: List<MotionSample>): Double {
        if (decay.size < 8) return 0.0
        val half = decay.size / 2
        val first = decay.subList(0, half)
        val second = decay.subList(half, decay.size)
        val mean = decay.map { it.magnitude.toDouble() }.average()
        val rmsFirst = rms(first.map { (it.magnitude - mean).toDouble() })
        val rmsSecond = rms(second.map { (it.magnitude - mean).toDouble() })
        if (rmsFirst <= 1e-6 || rmsSecond <= 1e-6) return 0.0
        val halfDurationSec = (second.last().timestampNs - first.first().timestampNs) / 1_000_000_000.0 / 2.0
        if (halfDurationSec <= 0.0) return 0.0
        return ln(rmsFirst / rmsSecond) / halfDurationSec
    }

    private fun rms(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        var sum = 0.0
        for (v in values) sum += v * v
        return sqrt(sum / values.size)
    }

    private fun stdDev(values: List<Double>, mean: Double): Double {
        if (values.isEmpty()) return 0.0
        var sum = 0.0
        for (v in values) sum += (v - mean) * (v - mean)
        return sqrt(sum / values.size)
    }
}
