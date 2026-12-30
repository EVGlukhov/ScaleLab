package com.evglukhov.scalelab.ui.experiment

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.sensors.MotionSample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val AxisXColor = Color(0xFFE53935)
private val AxisYColor = Color(0xFF43A047)
private val AxisZColor = Color(0xFF1E88E5)
private val MagnitudeColor = Color(0xFF9E9E9E)
private val GapColor = Color(0x55E53935)
private val BaselineColor = Color(0x3343A047)

private const val MAX_DRAW_POINTS = 600
private const val ZOOM_STEP = 1.5f
private const val MAX_ZOOM = 16f

/**
 * График ускорения: три оси, модуль, уровень фоновых колебаний и пропуски данных.
 * Поддерживает масштабирование по времени и прокрутку: при увеличении окно
 * сдвигается перетаскиванием, без увеличения показывается вся запись.
 * Для отображения ряд прореживается до [MAX_DRAW_POINTS] точек.
 */
@Composable
fun MotionChart(
    samples: List<MotionSample>,
    modifier: Modifier = Modifier,
    baselineRms: Double? = null,
    showMagnitude: Boolean = true,
    recordKey: Long? = samples.firstOrNull()?.timestampNs,
) {
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    // Масштаб и прокрутка сбрасываются при смене записи.
    var zoom by remember(recordKey) { mutableFloatStateOf(1f) }
    var windowStart by remember(recordKey) { mutableFloatStateOf(-1f) }

    val stride = max(1, samples.size / MAX_DRAW_POINTS)
    val drawnAll = if (stride <= 1) samples else samples.filterIndexed { index, _ -> index % stride == 0 }
    val total = drawnAll.size
    val visibleCount = if (zoom <= 1f || total <= 2) {
        total
    } else {
        max(2, (total / zoom).roundToInt().coerceAtMost(total))
    }
    val maxStart = (total - visibleCount).coerceAtLeast(0)
    val startIndex = if (windowStart < 0f) maxStart else windowStart.roundToInt().coerceIn(0, maxStart)
    val drawn = if (visibleCount >= total) drawnAll else drawnAll.subList(startIndex, startIndex + visibleCount)

    val currentStart by rememberUpdatedState(startIndex)
    val currentMaxStart by rememberUpdatedState(maxStart)
    val currentVisible by rememberUpdatedState(visibleCount)

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                .pointerInput(zoom, recordKey, total > 2) {
                    if (zoom <= 1f || total <= 2) return@pointerInput
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val delta = dragAmount.x / size.width * currentVisible
                        windowStart = (currentStart - delta).coerceIn(0f, currentMaxStart.toFloat())
                    }
                },
        ) {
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
                    size = androidx.compose.ui.geometry.Size(
                        ((pulseEnd - pulseStart).coerceAtLeast(1)) * stepX,
                        height,
                    ),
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = {
                    zoom = (zoom / ZOOM_STEP).coerceAtLeast(1f)
                    if (zoom <= 1f) windowStart = -1f
                },
                enabled = zoom > 1f,
            ) { Text("−") }
            Text(
                "масштаб ${"%.1f".format(zoom)}×",
                style = MaterialTheme.typography.labelSmall,
            )
            TextButton(
                onClick = { zoom = (zoom * ZOOM_STEP).coerceAtMost(MAX_ZOOM) },
                enabled = zoom < MAX_ZOOM && total > 2,
            ) { Text("+") }
            if (zoom > 1f) {
                TextButton(onClick = {
                    zoom = 1f
                    windowStart = -1f
                }) { Text("Сброс") }
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row {
        Canvas(modifier = Modifier.height(10.dp).width(16.dp)) {
            drawLine(
                color = color,
                start = Offset(0f, size.height / 2),
                end = Offset(size.width, size.height / 2),
                strokeWidth = 3f,
            )
        }
        Text(" $label", style = MaterialTheme.typography.labelSmall)
    }
}
