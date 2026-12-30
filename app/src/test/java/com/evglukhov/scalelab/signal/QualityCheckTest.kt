package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.sensors.CadenceStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityCheckTest {

    private fun checkFirst(change: (CycleFeatures) -> CycleFeatures): QualityFlag {
        val original = features()
        val cycles = original.cycles.toMutableList()
        cycles[0] = change(cycles.first())
        return QualityCheck.check(
            original.copy(cycles = cycles), goodCadence, 20f,
            config = com.evglukhov.scalelab.experiment.TrialConfig(),
        ).flag
    }

    @Test
    fun checksAllPhaseDurations() {
        assertEquals(QualityFlag.OK, checkFirst { it })
        assertEquals(QualityFlag.INCOMPLETE_CYCLES, checkFirst { it.copy(baselineSpanMs = 100.0) })
        assertEquals(QualityFlag.INCOMPLETE_CYCLES, checkFirst { it.copy(pulseSpanMs = 50.0) })
        assertEquals(QualityFlag.INCOMPLETE_CYCLES, checkFirst { it.copy(decaySpanMs = 0.0) })
    }

    @Test
    fun rejectsIndividualBadCycles() {
        assertEquals(QualityFlag.NO_RESPONSE, checkFirst { it.copy(pulseRms = 0.0) })
        assertEquals(QualityFlag.DRIFT, checkFirst { it.copy(baselineDrift = -0.5) })
        assertEquals(QualityFlag.UNSTABLE_BASELINE, checkFirst { it.copy(baselineStd = 0.5) })
    }

    private val goodCadence = CadenceStats(
        sampleCount = 400,
        durationSec = 4.0,
        medianIntervalMs = 10.0,
        p95IntervalMs = 12.0,
        maxGapMs = 20.0,
        effectiveRateHz = 100.0,
        gapCount = 0,
    )

    private fun features(
        sampleCount: Int = 1200,
        baselineStd: Double = 0.01,
        maxRaw: Double = 10.3,
        drift: Double = 0.0,
        pulseRms: Double = 0.35,
        maxAbsAxis: Double = 9.9,
        cycleCount: Int = 3,
    ) = ChannelFeatures(
        sampleCount = sampleCount,
        sampleRateHz = 100.0,
        baselineMean = 9.81,
        baselineRms = 0.01,
        baselineStd = baselineStd,
        pulseRms = pulseRms,
        decayRms = 0.1,
        peak = 0.5,
        maxRawMagnitude = maxRaw,
        maxAbsAx = maxAbsAxis,
        maxAbsAy = maxAbsAxis,
        maxAbsAz = maxAbsAxis,
        peakHz = 10.0,
        bands = emptyList(),
        decayEnergy = 0.01,
        decayRatePerSec = 3.0,
        deltaRms = pulseRms - 0.01,
        onsetOffsetMs = 5.0,
        baselineDrift = drift,
        cycles = List(cycleCount) {
            CycleFeatures(
                index = it + 1,
                sampleCount = sampleCount / cycleCount.coerceAtLeast(1),
                baselineMean = 9.81,
                baselineRms = 0.01,
                baselineStd = baselineStd,
                baselineSpanMs = 1990.0,
                pulseSpanMs = 390.0,
                decaySpanMs = 1590.0,
                pulseSampleCount = 40,
                decaySampleCount = 160,
                pulseRms = pulseRms,
                decayRms = 0.1,
                peak = 0.5,
                peakHz = 10.0,
                bands = emptyList(),
                decayEnergy = 0.01,
                decayRatePerSec = 3.0,
                deltaRms = pulseRms - 0.01,
                onsetOffsetMs = 5.0,
                baselineDrift = drift,
                maxAbsAx = maxAbsAxis,
                maxAbsAy = maxAbsAxis,
                maxAbsAz = maxAbsAxis,
            )
        },
        repeatability = Repeatability(
            cycleCount = cycleCount,
            pulseRmsStd = 0.01,
            pulseRmsCv = 0.03,
            peakHzStd = 0.2,
            peakStd = 0.02,
            deltaRmsStd = 0.01,
        ),
    )

    @Test
    fun `корректная запись принимается`() {
        val result = QualityCheck.check(features(), goodCadence, maxRange = 78.4f)
        assertTrue(result.ok)
        assertEquals(QualityFlag.OK, result.flag)
    }

    @Test
    fun `отсутствие данных не даёт оценки`() {
        val result = QualityCheck.check(null, goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.NO_DATA, result.flag)
    }

    @Test
    fun `слишком короткая запись отклоняется`() {
        val result = QualityCheck.check(features(sampleCount = 20), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.TOO_FEW_SAMPLES, result.flag)
    }

    @Test
    fun `пропуски данных отклоняются`() {
        val gaps = goodCadence.copy(maxGapMs = 400.0, gapCount = 1)
        val result = QualityCheck.check(features(), gaps, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.LARGE_GAPS, result.flag)
    }

    @Test
    fun `клиппинг датчика отклоняется`() {
        val result = QualityCheck.check(features(maxRaw = 78.0, maxAbsAxis = 78.0), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.CLIPPED, result.flag)
    }

    @Test
    fun `нестабильный фон отклоняется`() {
        val result = QualityCheck.check(features(baselineStd = 0.6), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.UNSTABLE_BASELINE, result.flag)
        assertTrue(result.reason!!.contains("сдвинулся"))
    }

    @Test
    fun `дрейф нуля отклоняется`() {
        val result = QualityCheck.check(features(drift = 0.7), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.DRIFT, result.flag)
    }

    @Test
    fun `клиппинг одной оси отклоняется даже при нормальном модуле`() {
        // Модуль 10.3 м/с² далёк от предела, но ось X упёрлась в диапазон.
        val result = QualityCheck.check(features(maxRaw = 10.3, maxAbsAxis = 78.0), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.CLIPPED, result.flag)
    }

    @Test
    fun `отсутствие отклика вибромотора отклоняется`() {
        val result = QualityCheck.check(features(pulseRms = 0.005), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.NO_RESPONSE, result.flag)
    }

    @Test
    fun `отклик на уровне фона отклоняется`() {
        val result = QualityCheck.check(features(pulseRms = 0.015), goodCadence, maxRange = 78.4f)
        assertFalse(result.ok)
        assertEquals(QualityFlag.NO_RESPONSE, result.flag)
    }

    @Test
    fun `неполный набор циклов отклоняется`() {
        val result = QualityCheck.check(
            features(cycleCount = 1),
            goodCadence,
            maxRange = 78.4f,
            expectedCycles = 3,
        )
        assertFalse(result.ok)
        assertEquals(QualityFlag.INCOMPLETE_CYCLES, result.flag)
    }

    @Test
    fun `полный набор циклов принимается`() {
        val result = QualityCheck.check(
            features(cycleCount = 3),
            goodCadence,
            maxRange = 78.4f,
            expectedCycles = 3,
        )
        assertTrue(result.ok)
        assertEquals(QualityFlag.OK, result.flag)
    }
}
