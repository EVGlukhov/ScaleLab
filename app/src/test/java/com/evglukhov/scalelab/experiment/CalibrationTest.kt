package com.evglukhov.scalelab.experiment

import org.junit.Assert.assertEquals
import org.junit.Test

class CalibrationTest {
    @Test
    fun reverseRouteHasFiveReadingsPerPlacementAndUsesAdjacentZeros() {
        var series = Calibration(mode = CalibrationMode.REVERSE, warmups = 2,
            step = CalibrationStep.EMPTY, ids = listOf("tare"))
        val masses = listOf(0L, 52520L, 0L, 22520L, 0L, 12000L, 0L, 5000L, 0L)
        val levels = listOf(0.8, 0.4, 0.7, 0.5, 0.6, 0.5, 0.5, 0.45, 0.4)
        masses.forEachIndexed { index, mass ->
            repeat(5) { n ->
                assertEquals(index + 1, series.stage)
                assertEquals(mass, series.massMg)
                assertEquals(n, series.readings.size)
                series = series.accepted("$index-$n", levels[index] + (n - 2) * 0.01)
            }
        }
        assertEquals(CalibrationStep.COMPLETE, series.step)
        assertEquals(46, series.ids.distinct().size)
        assertEquals(0.4, series.stats.last().zero!!, 1e-8)
        listOf(-0.35, -0.15, -0.05, 0.0).forEachIndexed { i, expected ->
            assertEquals(expected, series.localDelta(i)!!, 1e-8)
        }
    }

    @Test
    fun tableRouteChecksZeroAfterEveryLoad() {
        assertEquals(listOf(3000L, 5000L, 5630L, 6000L, 10000L, 12000L, 15000L,
            16890L, 22520L, 34520L, 52520L), tableLoads.map { it.massMg })
        assertEquals(listOf(1, 3, 2, 4), tableLoads.last().counts)
        var series = Calibration(mode = CalibrationMode.TABLE)
        assertEquals(true, series.warming)
        series = series.copy(warmups = 2)
        assertEquals("tare", series.role)
        series = series.copy(step = CalibrationStep.EMPTY, ids = listOf("tare"))
        repeat(5) { series = series.accepted("empty$it", 0.4) }
        assertEquals(0.4, series.baseline!!, 1e-8)
        tableLoads.forEachIndexed { index, load ->
            assertEquals(load, series.load)
            assertEquals(load.massMg, series.massMg)
            repeat(5) { n -> series = series.accepted("$index-$n", 0.5 + n * 0.01) }
            assertEquals("zero_check", series.role)
            assertEquals(0L, series.massMg)
            series = series.accepted("zero$index", 0.41)
            assertEquals(0.52, series.stats.last().mean, 1e-8)
            assertEquals(0.41, series.stats.last().zero!!, 1e-8)
        }
        assertEquals(CalibrationStep.COMPLETE, series.step)
        assertEquals(72, series.ids.distinct().size)
    }

    @Test
    fun fiveEmptyThenFiveLoaded() {
        var series = Calibration(step = CalibrationStep.EMPTY, ids = listOf("tare"))
        assertEquals(0L, series.massMg)
        repeat(5) {
            assertEquals(CalibrationStep.EMPTY, series.step)
            series = series.accepted("empty$it", 0.4)
        }
        assertEquals(CalibrationStep.LOAD, series.step)
        assertEquals(emptyList<Double>(), series.readings)
        series = series.copy(coin = coins[3], count = 2)
        assertEquals(11260L, series.massMg)
        repeat(5) {
            assertEquals(CalibrationStep.LOAD, series.step)
            series = series.accepted("load$it", 0.6)
        }
        assertEquals(CalibrationStep.COMPLETE, series.step)
        assertEquals(5, series.readings.size)
        assertEquals(11, series.ids.distinct().size)
        assertEquals("tare", series.ids.first())
    }

    @Test(expected = IllegalStateException::class)
    fun noSixthMeasurement() {
        Calibration(step = CalibrationStep.COMPLETE).accepted("extra", 0.3)
    }
}
