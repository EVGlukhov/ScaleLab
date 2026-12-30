package com.evglukhov.scalelab.signal

import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.sensors.MotionSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleSegmenterTest {

    @Test
    fun `три цикла разделяются по фазам`() {
        val samples = buildCycles(cycles = 3, baseline = 5, pulse = 5, decay = 5)

        val cycles = CycleSegmenter.split(samples)

        assertEquals(3, cycles.size)
        assertEquals(listOf(1, 2, 3), cycles.map { it.index })
        cycles.forEach { cycle ->
            assertEquals(5, cycle.baseline.size)
            assertEquals(5, cycle.pulse.size)
            assertEquals(5, cycle.decay.size)
            assertEquals(10, cycle.response.size)
        }
    }

    @Test
    fun `фрагмент без отклика не считается циклом`() {
        val samples = List(5) { sample(it.toLong(), RecordingPhase.BASELINE) }

        assertTrue(CycleSegmenter.split(samples).isEmpty())
    }

    @Test
    fun `повторный импульс без фазы фона начинает новый цикл`() {
        val samples = ArrayList<MotionSample>()
        var t = 0L
        repeat(3) { samples += sample(t++, RecordingPhase.PULSE) }
        repeat(3) { samples += sample(t++, RecordingPhase.DECAY) }
        repeat(3) { samples += sample(t++, RecordingPhase.PULSE) }
        repeat(3) { samples += sample(t++, RecordingPhase.DECAY) }

        val cycles = CycleSegmenter.split(samples)

        assertEquals(2, cycles.size)
        assertTrue("У второго цикла нет фазы фона", cycles[1].baseline.isEmpty())
        assertEquals(3, cycles[1].pulse.size)
        assertEquals(3, cycles[1].decay.size)
    }

    @Test
    fun `цикл содержит только свои отсчёты`() {
        val samples = buildCycles(cycles = 2, baseline = 2, pulse = 2, decay = 2)

        val cycles = CycleSegmenter.split(samples)

        val firstTimestamps = cycles[0].all.map { it.timestampNs }
        val secondTimestamps = cycles[1].all.map { it.timestampNs }
        assertTrue(firstTimestamps.max() < secondTimestamps.min())
        assertEquals(6, firstTimestamps.size)
        assertEquals(6, secondTimestamps.size)
    }

    private fun buildCycles(
        cycles: Int,
        baseline: Int,
        pulse: Int,
        decay: Int,
    ): List<MotionSample> {
        val samples = ArrayList<MotionSample>()
        var t = 0L
        repeat(cycles) {
            repeat(baseline) { samples += sample(t++, RecordingPhase.BASELINE) }
            repeat(pulse) { samples += sample(t++, RecordingPhase.PULSE) }
            repeat(decay) { samples += sample(t++, RecordingPhase.DECAY) }
        }
        return samples
    }

    private fun sample(index: Long, phase: RecordingPhase): MotionSample =
        MotionSample(
            timestampNs = index * 10_000_000L,
            ax = 0f,
            ay = 0f,
            az = 9.81f,
            phase = phase,
        )
}
