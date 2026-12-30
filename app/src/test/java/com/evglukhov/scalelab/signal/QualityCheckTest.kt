package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.sensors.CadenceStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityCheckTest {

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
        sampleCount: Int = 400,
        baselineStd: Double = 0.01,
        maxRaw: Double = 10.3,
        drift: Double = 0.0,
    ) = ChannelFeatures(
        sampleCount = sampleCount,
        sampleRateHz = 100.0,
        baselineMean = 9.81,
        baselineRms = 0.01,
        baselineStd = baselineStd,
        pulseRms = 0.35,
        decayRms = 0.1,
        peak = 0.5,
        maxRawMagnitude = maxRaw,
        peakHz = 10.0,
        bands = emptyList(),
        decayEnergy = 0.01,
        decayRatePerSec = 3.0,
        deltaRms = 0.34,
        onsetOffsetMs = 5.0,
        baselineDrift = drift,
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
        val result = QualityCheck.check(features(maxRaw = 78.0), goodCadence, maxRange = 78.4f)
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
}
