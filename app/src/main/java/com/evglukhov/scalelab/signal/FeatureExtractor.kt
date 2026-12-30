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

/** Признаки одного цикла возбуждения. Спектр и затухание считаются только внутри цикла. */
data class CycleFeatures(
    val index: Int,
    val sampleCount: Int,
    val baselineMean: Double,
    val baselineRms: Double,
    val baselineStd: Double,
    val pulseSampleCount: Int,
    val decaySampleCount: Int,
    val pulseRms: Double,
    val decayRms: Double,
    /** Максимум отклонения модуля ускорения от уровня тары в импульсе и затухании цикла, м/с². */
    val peak: Double,
    val peakHz: Double,
    val bands: List<BandEnergy>,
    /** Энергия колебаний после выключения вибромотора в этом цикле, м²/с⁴·с. */
    val decayEnergy: Double,
    /** Скорость затухания огибающей этого цикла, 1/с. 0 — оценить не удалось. */
    val decayRatePerSec: Double,
    val deltaRms: Double,
    /** Задержка начала отклика от команды вибрации этого цикла, мс. null — не обнаружен. */
    val onsetOffsetMs: Double?,
    val baselineDrift: Double,
    val maxAbsAx: Double,
    val maxAbsAy: Double,
    val maxAbsAz: Double,
    val baselineSpanMs: Double = 0.0,
    val pulseSpanMs: Double = 0.0,
    val decaySpanMs: Double = 0.0,
)

/** Разброс признаков между циклами одной установки. */
data class Repeatability(
    val cycleCount: Int,
    val pulseRmsStd: Double,
    /** Коэффициент вариации RMS импульса: std / mean. */
    val pulseRmsCv: Double,
    val peakHzStd: Double,
    val peakStd: Double,
    val deltaRmsStd: Double,
)

/**
 * Признаки одного канала (акселерометр) для одной установки предмета.
 * Агрегаты — средние по циклам; исходные значения по циклам сохранены в [cycles].
 */
data class ChannelFeatures(
    val sampleCount: Int,
    val sampleRateHz: Double,
    val baselineMean: Double,
    val baselineRms: Double,
    val baselineStd: Double,
    val pulseRms: Double,
    val decayRms: Double,
    val peak: Double,
    /** Максимальный сырой модуль ускорения за запись, м/с² — для контроля клиппинга. */
    val maxRawMagnitude: Double,
    /** Максимальные |ax|, |ay|, |az| за запись — клиппинг проверяется по каждой оси. */
    val maxAbsAx: Double,
    val maxAbsAy: Double,
    val maxAbsAz: Double,
    val peakHz: Double,
    val bands: List<BandEnergy>,
    val decayEnergy: Double,
    val decayRatePerSec: Double,
    val deltaRms: Double,
    val onsetOffsetMs: Double?,
    val baselineDrift: Double,
    val cycles: List<CycleFeatures>,
    val repeatability: Repeatability,
)

object FeatureExtractor {

    private val BAND_EDGES = doubleArrayOf(0.0, 5.0, 10.0, 20.0, 40.0, 80.0, 160.0)

    private const val GAP_FACTOR = Cadence.GAP_FACTOR

    /**
     * Извлекает признаки по каждому циклу отдельно и агрегирует их.
     * [vibrationStartsNs] — метки команд вибрации в порядке циклов.
     */
    fun extract(
        samples: List<MotionSample>,
        vibrationStartsNs: List<Long> = emptyList(),
    ): ChannelFeatures? {
        if (samples.isEmpty()) return null
        val segments = CycleSegmenter.split(samples)
        if (segments.isEmpty()) return null

        val overallCadence = Cadence.compute(samples.map { it.timestampNs })
        val fallbackRate = if (overallCadence.effectiveRateHz > 0.0) overallCadence.effectiveRateHz else 50.0
        val cycles = segments.mapIndexed { i, segment ->
            computeCycle(segment, vibrationStartsNs.getOrNull(i), fallbackRate)
        }

        val baselineSamples = samples.filter { it.phase == RecordingPhase.BASELINE }
        val baselineMagnitudes = baselineSamples.map { it.magnitude.toDouble() }
        val baselineMean = if (baselineMagnitudes.isNotEmpty()) {
            baselineMagnitudes.average()
        } else {
            cycles.map { it.baselineMean }.average()
        }
        val baselineStd = if (baselineMagnitudes.size > 1) stdDev(baselineMagnitudes, baselineMean) else 0.0
        val baselineRms = rms(baselineMagnitudes.map { it - baselineMean })

        val pulseCycles = cycles.filter { it.pulseSampleCount > 0 }
        val decayCycles = cycles.filter { it.decaySampleCount > 0 }
        val spectralCycles = cycles.filter { it.peakHz > 0.0 }

        val pulseRms = meanOrZero(pulseCycles.map { it.pulseRms })
        val decayRms = meanOrZero(decayCycles.map { it.decayRms })
        val peak = cycles.maxOfOrNull { it.peak } ?: 0.0
        val deltaRms = meanOrZero(pulseCycles.map { it.deltaRms })
        val decayEnergy = meanOrZero(decayCycles.map { it.decayEnergy })
        val decayRate = meanOrZero(decayCycles.map { it.decayRatePerSec })
        val peakHz = meanOrZero(spectralCycles.map { it.peakHz })
        val drift = meanOrZero(cycles.map { it.baselineDrift })
        val onsets = cycles.mapNotNull { it.onsetOffsetMs }
        val onsetOffsetMs = if (onsets.isNotEmpty()) onsets.average() else null

        val bandCount = BAND_EDGES.size - 1
        val bands = (0 until bandCount).map { i ->
            BandEnergy(
                fromHz = BAND_EDGES[i],
                toHz = BAND_EDGES[i + 1],
                energy = meanOrZero(cycles.map { cycle -> cycle.bands.getOrNull(i)?.energy ?: 0.0 }),
            )
        }

        val pulseRmsValues = pulseCycles.map { it.pulseRms }
        val pulseRmsStd = stdDev(pulseRmsValues, meanOrZero(pulseRmsValues))
        val repeatability = Repeatability(
            cycleCount = cycles.size,
            pulseRmsStd = pulseRmsStd,
            pulseRmsCv = if (pulseRms > 1e-9) pulseRmsStd / pulseRms else 0.0,
            peakHzStd = stdDev(spectralCycles.map { it.peakHz }, peakHz),
            peakStd = cycles.map { it.peak }.let { stdDev(it, it.average()) },
            deltaRmsStd = stdDev(pulseCycles.map { it.deltaRms }, deltaRms),
        )

        return ChannelFeatures(
            sampleCount = samples.size,
            sampleRateHz = fallbackRate,
            baselineMean = baselineMean,
            baselineRms = baselineRms,
            baselineStd = baselineStd,
            pulseRms = pulseRms,
            decayRms = decayRms,
            peak = peak,
            maxRawMagnitude = samples.maxOf { it.magnitude.toDouble() },
            maxAbsAx = samples.maxOf { abs(it.ax).toDouble() },
            maxAbsAy = samples.maxOf { abs(it.ay).toDouble() },
            maxAbsAz = samples.maxOf { abs(it.az).toDouble() },
            peakHz = peakHz,
            bands = bands,
            decayEnergy = decayEnergy,
            decayRatePerSec = decayRate,
            deltaRms = deltaRms,
            onsetOffsetMs = onsetOffsetMs,
            baselineDrift = drift,
            cycles = cycles,
            repeatability = repeatability,
        )
    }

    private fun computeCycle(
        segment: CycleSegment,
        vibrationStartNs: Long?,
        fallbackRateHz: Double,
    ): CycleFeatures {
        val baseline = segment.baseline
        val pulse = segment.pulse
        val decay = segment.decay
        val response = segment.response
        val all = segment.all

        val baselineMagnitudes = baseline.map { it.magnitude.toDouble() }
        val baselineMean = when {
            baselineMagnitudes.isNotEmpty() -> baselineMagnitudes.average()
            response.isNotEmpty() -> response.map { it.magnitude.toDouble() }.average()
            else -> 0.0
        }
        val baselineStd = if (baselineMagnitudes.size > 1) stdDev(baselineMagnitudes, baselineMean) else 0.0
        val baselineRms = rms(baselineMagnitudes.map { it - baselineMean })
        val pulseRms = rms(pulse.map { it.magnitude - baselineMean })
        val decayRms = rms(decay.map { it.magnitude - baselineMean })
        val peak = response.maxOfOrNull { abs(it.magnitude - baselineMean).toDouble() } ?: 0.0

        val cadence = Cadence.compute(all.map { it.timestampNs })
        val rate = if (cadence.effectiveRateHz > 0.0) cadence.effectiveRateHz else fallbackRateHz

        val decayEnergy = decay.sumOf { s ->
            val c = (s.magnitude - baselineMean).toDouble()
            c * c
        } / rate
        val decayRate = estimateDecayRate(decay, baselineMean)

        val spectrum = responseSpectrum(response, rate, cadence.medianIntervalMs / 1000.0)
        val peakHz = if (spectrum.amplitudes.isNotEmpty()) {
            SpectrumAnalyzer.peakFrequency(spectrum, minHz = max(2.0, spectrum.binHz), maxHz = rate / 2.0 * 0.95)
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
            decay.takeLast(tailSize).map { it.magnitude.toDouble() }.average() - baselineMean
        } else {
            0.0
        }

        fun spanMs(samples: List<MotionSample>) = if (samples.size < 2) 0.0 else
            (samples.last().timestampNs - samples.first().timestampNs) / 1_000_000.0

        return CycleFeatures(
            baselineSpanMs = spanMs(segment.baseline),
            pulseSpanMs = spanMs(pulse),
            decaySpanMs = spanMs(decay),
            index = segment.index,
            sampleCount = all.size,
            baselineMean = baselineMean,
            baselineRms = baselineRms,
            baselineStd = baselineStd,
            pulseSampleCount = pulse.size,
            decaySampleCount = decay.size,
            pulseRms = pulseRms,
            decayRms = decayRms,
            peak = peak,
            peakHz = peakHz,
            bands = bands,
            decayEnergy = decayEnergy,
            decayRatePerSec = decayRate,
            deltaRms = pulseRms - baselineRms,
            onsetOffsetMs = onsetOffsetMs,
            baselineDrift = drift,
            maxAbsAx = all.maxOfOrNull { abs(it.ax).toDouble() } ?: 0.0,
            maxAbsAy = all.maxOfOrNull { abs(it.ay).toDouble() } ?: 0.0,
            maxAbsAz = all.maxOfOrNull { abs(it.az).toDouble() } ?: 0.0,
        )
    }

    private fun responseSpectrum(
        response: List<MotionSample>,
        sampleRateHz: Double,
        medianIntervalSec: Double,
    ): SpectrumAnalyzer.Spectrum {
        if (response.size < 4) {
            return SpectrumAnalyzer.Spectrum(DoubleArray(0), DoubleArray(0), sampleRateHz)
        }
        val firstNs = response.first().timestampNs
        val times = DoubleArray(response.size) { (response[it].timestampNs - firstNs) / 1_000_000_000.0 }
        val values = DoubleArray(response.size) { response[it].magnitude.toDouble() }
        val gapThreshold = if (medianIntervalSec > 0) medianIntervalSec * GAP_FACTOR * 2 else 0.2
        val uniform = Resampler.longestUniformSegment(times, values, gapThreshold, sampleRateHz)
        if (uniform.size < 4) {
            return SpectrumAnalyzer.Spectrum(DoubleArray(0), DoubleArray(0), sampleRateHz)
        }
        return SpectrumAnalyzer.amplitudeSpectrum(uniform, sampleRateHz)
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

    private fun estimateDecayRate(decay: List<MotionSample>, baselineMean: Double): Double {
        if (decay.size < 8) return 0.0
        val half = decay.size / 2
        val first = decay.subList(0, half)
        val second = decay.subList(half, decay.size)
        val rmsFirst = rms(first.map { (it.magnitude - baselineMean).toDouble() })
        val rmsSecond = rms(second.map { (it.magnitude - baselineMean).toDouble() })
        if (rmsFirst <= 1e-6 || rmsSecond <= 1e-6) return 0.0
        val halfDurationSec = (second.last().timestampNs - first.first().timestampNs) / 1_000_000_000.0 / 2.0
        if (halfDurationSec <= 0.0) return 0.0
        return ln(rmsFirst / rmsSecond) / halfDurationSec
    }

    private fun meanOrZero(values: List<Double>): Double =
        if (values.isEmpty()) 0.0 else values.average()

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
