package com.evglukhov.scalelab.ui.experiment

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.sensors.MotionSample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val AxisXColor = Color(0xFFE53935)
private val AxisYColor = Color(0xFF43A047)
private val AxisZColor = Color(0xFF1E88E5)
private val MagnitudeColor = Color(0xFF9E9E9E)
private val GapColor = Color(0x55E53935)
private val BaselineColor = Color(0x3343A047)

private const val MAX_DRAW_POINTS = 600

/**
 * График ускорения: три оси, модуль, уровень фоновых колебаний и пропуски данных.
 * Для отображения ряд прореживается до [MAX_DRAW_POINTS] точек.
 */
@Composable
fun MotionChart(
    samples: List<MotionSample>,
    modifier: Modifier = Modifier,
    baselineRms: Double? = null,
    showMagnitude: Boolean = true,
) {
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
        ) {
            if (samples.size < 2) return@Canvas

            val stride = max(1, samples.size / MAX_DRAW_POINTS)
            val drawn = samples.filterIndexed { index, _ -> index % stride == 0 }
            if (drawn.size < 2) return@Canvas

            val magnitudes = drawn.map { it.magnitude.toDouble() }
            var minValue = drawn.minOf { min(it.ax, min(it.ay, it.az)).toDouble() }
            var maxValue = drawn.maxOf { max(it.ax, max(it.ay, it.az)).toDouble() }
            if (showMagnitude) {
                minValue = min(minValue, magnitudes.min())
                maxValue = max(maxValue, magnitudes.max())
            }
            val padding = max(0.05, (maxValue - minValue) * 0.1)
            minValue -= padding
            maxValue += padding
            val range = (maxValue - minValue).coerceAtLeast(1e-6)

            val width = size.width
            val height = size.height
            val stepX = width / (drawn.size - 1)
            fun yOf(value: Double): Float =
                (height - ((value - minValue) / range * height)).toFloat()

            // Горизонтальная нулевая линия.
            val zeroY = yOf(0.0)
            if (zeroY in 0f..height) {
                drawLine(
                    color = outlineColor,
                    start = Offset(0f, zeroY),
                    end = Offset(width, zeroY),
                    strokeWidth = 1f,
                )
            }

            // Уровень фоновых колебаний вокруг среднего модуля.
            if (baselineRms != null && baselineRms > 0.0) {
                val mean = magnitudes.average()
                val top = yOf(mean + baselineRms)
                val bottom = yOf(mean - baselineRms)
                drawRect(
                    color = BaselineColor,
                    topLeft = Offset(0f, min(top, bottom)),
                    size = androidx.compose.ui.geometry.Size(width, abs(bottom - top)),
                )
            }

            // Пропуски: интервалы, превышающие медианный более чем в 3 раза.
            val intervals = ArrayList<Double>(drawn.size - 1)
            for (i in 1 until drawn.size) {
                intervals.add((drawn[i].timestampNs - drawn[i - 1].timestampNs) / 1_000_000.0)
            }
            val median = intervals.sorted().let { it[it.size / 2] }
            for (i in intervals.indices) {
                if (intervals[i] > median * 3.0) {
                    val x = (i + 1) * stepX
                    drawLine(
                        color = GapColor,
                        start = Offset(x, 0f),
                        end = Offset(x, height),
                        strokeWidth = 4f,
                    )
                }
            }

            // Фазы: лёгкая подсветка фона импульса.
            val pulseStart = drawn.indexOfFirst { it.phase == RecordingPhase.PULSE }
            if (pulseStart >= 0) {
                val pulseEnd = drawn.indexOfLast { it.phase == RecordingPhase.PULSE }
                drawRect(
                    color = Color(0x14FFC107),
                    topLeft = Offset(pulseStart * stepX, 0f),
                    size = androidx.compose.ui.geometry.Size(((pulseEnd - pulseStart).coerceAtLeast(1)) * stepX, height),
                )
            }

            val strokeWidth = 1.5.dp.toPx()
            fun drawSeries(selector: (MotionSample) -> Float, color: Color, dashed: Boolean = false) {
                val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) else null
                var previous: Offset? = null
                for (i in drawn.indices) {
                    val point = Offset(i * stepX, yOf(selector(drawn[i]).toDouble()))
                    previous?.let { start ->
                        drawLine(
                            color = color,
                            start = start,
                            end = point,
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round,
                            pathEffect = effect,
                        )
                    }
                    previous = point
                }
            }

            drawSeries({ it.ax }, AxisXColor)
            drawSeries({ it.ay }, AxisYColor)
            drawSeries({ it.az }, AxisZColor)
            if (showMagnitude) {
                drawSeries({ it.magnitude }, MagnitudeColor, dashed = true)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LegendItem("X", AxisXColor)
            LegendItem("Y", AxisYColor)
            LegendItem("Z", AxisZColor)
            if (showMagnitude) LegendItem("модуль", MagnitudeColor)
        }
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row {
        Canvas(modifier = Modifier.height(10.dp).width(16.dp)) {
            drawLine(color = color, start = Offset(0f, size.height / 2), end = Offset(size.width, size.height / 2), strokeWidth = 3f)
        }
        Text(" $label", style = MaterialTheme.typography.labelSmall)
    }
}
