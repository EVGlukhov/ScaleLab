package com.evglukhov.scalelab.ui.experiment

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.evglukhov.scalelab.experiment.LoadMode
import com.evglukhov.scalelab.experiment.TrialPhase
import com.evglukhov.scalelab.signal.ChannelFeatures

@Composable
fun ExperimentScreen(
    viewModel: ExperimentViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Эксперимент", style = MaterialTheme.typography.headlineSmall)

        Text(
            "Положите телефон экраном вверх на устойчивый стол. Режим «С картой»: " +
                "пластиковая карта лежит на экране целиком по контуру.",
            style = MaterialTheme.typography.bodySmall,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LoadMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.mode == mode,
                    onClick = { viewModel.setMode(mode) },
                    enabled = !state.running,
                    label = { Text(mode.label) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.referenceMassText,
                onValueChange = { viewModel.setReferenceMassText(it) },
                label = { Text("Контрольная масса, г") },
                enabled = !state.running,
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.uncertaintyText,
                onValueChange = { viewModel.setUncertaintyText(it) },
                label = { Text("Неопределённость, мг") },
                enabled = !state.running,
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        OutlinedTextField(
            value = state.surface,
            onValueChange = { viewModel.setSurface(it) },
            label = { Text("Поверхность стола") },
            enabled = !state.running,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.caseType,
                onValueChange = { viewModel.setCaseType(it) },
                label = { Text("Чехол") },
                enabled = !state.running,
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.position,
                onValueChange = { viewModel.setPosition(it) },
                label = { Text("Положение устройства") },
                enabled = !state.running,
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        Column {
            Text("Амплитуда вибрации: ${state.vibrationAmplitude} из 255")
            Slider(
                value = state.vibrationAmplitude.toFloat(),
                onValueChange = { viewModel.setAmplitude(it.toInt()) },
                valueRange = 1f..255f,
                enabled = !state.running,
            )
            Text(
                "Если вибрация сдвигает предмет, уменьшите амплитуду. Не удерживайте груз рукой.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { viewModel.tare() },
                enabled = !state.running && !state.taring,
                modifier = Modifier.weight(1f),
            ) { Text(if (state.taring) "Обнуление…" else "Обнулить") }

            if (state.running) {
                Button(
                    onClick = { viewModel.stop() },
                    modifier = Modifier.weight(1f),
                ) { Text("Стоп") }
            } else {
                Button(
                    onClick = { viewModel.start() },
                    modifier = Modifier.weight(1f),
                ) { Text("Начать через 3 с") }
            }
        }

        state.tareRms?.let { rms ->
            Text(
                "Уровень фона после обнуления: %.4f м/с²".format(rms),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (state.running) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val progress = state.progress
                    Text(
                        phaseTitle(progress.phase, progress.cycle, progress.cycles),
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(8.dp))
                    val fraction = if (progress.phaseDurationMs > 0) {
                        (progress.phaseElapsedMs.toFloat() / progress.phaseDurationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Цикл ${progress.cycle} из ${progress.cycles}: фон 2 с → импульс 0,4 с → затухание 1,6 с",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        MotionChart(
            samples = state.chartSamples,
            baselineRms = state.tareRms,
        )

        state.message?.let { message ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(message, modifier = Modifier.padding(12.dp))
            }
        }

        state.result?.let { result ->
            ResultCard(result)
        }
    }
}

private fun phaseTitle(phase: TrialPhase, cycle: Int, cycles: Int): String = when (phase) {
    TrialPhase.COUNTDOWN -> "Обратный отсчёт: уберите руки"
    TrialPhase.BASELINE -> "Фон: цикл $cycle из $cycles"
    TrialPhase.PULSE -> "Импульс вибрации: цикл $cycle из $cycles"
    TrialPhase.DECAY -> "Затухание: цикл $cycle из $cycles"
    TrialPhase.ANALYSIS -> "Анализ записи"
    TrialPhase.DONE -> "Готово"
    TrialPhase.FAILED -> "Остановлено"
    TrialPhase.IDLE -> "Ожидание"
}

@Composable
private fun ResultCard(result: TrialResultUi) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Результат", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("Установка: ${result.trialId}", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            if (result.interrupted) {
                Text("Запуск прерван и помечен как незаконченный", color = MaterialTheme.colorScheme.error)
            } else if (result.quality.ok) {
                Text("Качество записи: OK", color = MaterialTheme.colorScheme.primary)
            } else {
                Text(
                    "Отказ: ${result.quality.reason ?: result.quality.flag.label}",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val features = result.features
            if (features != null) {
                Spacer(Modifier.height(8.dp))
                FeatureRows(features)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Частота записи: %.1f Гц, отсчётов: %d, разрывов: %d".format(
                    result.cadence.effectiveRateHz,
                    result.cadence.sampleCount,
                    result.cadence.gapCount,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Оценка массы не выполняется: модель не обучена.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun FeatureRows(f: ChannelFeatures) {
    val rows = listOf(
        "RMS фона" to "%.4f м/с²".format(f.baselineRms),
        "RMS импульса" to "%.4f м/с²".format(f.pulseRms),
        "RMS затухания" to "%.4f м/с²".format(f.decayRms),
        "Изменение относительно тары" to "%.4f м/с²".format(f.deltaRms),
        "Максимум отклика" to "%.4f м/с²".format(f.peak),
        "Пиковая частота" to "%.1f Гц".format(f.peakHz),
        "Энергия после выключения" to "%.6f".format(f.decayEnergy),
        "Скорость затухания" to "%.2f 1/с".format(f.decayRatePerSec),
        "Задержка отклика" to (f.onsetOffsetMs?.let { "%.1f мс".format(it) } ?: "не обнаружен"),
        "Дрейф нуля" to "%.4f м/с²".format(f.baselineDrift),
        "Устойчивость фона (σ)" to "%.4f м/с²".format(f.baselineStd),
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEach { (label, value) ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.bodySmall)
                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
        }
    }
}
