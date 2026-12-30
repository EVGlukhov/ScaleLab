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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.evglukhov.scalelab.experiment.CalibrationStep
import com.evglukhov.scalelab.experiment.REPEATS
import com.evglukhov.scalelab.experiment.coins
import com.evglukhov.scalelab.experiment.CalibrationMode
import com.evglukhov.scalelab.ui.history.ZipExport
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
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
        val series = state.calibration
        val step = series.step
        val setup = step == CalibrationStep.SETUP
        val complete = step == CalibrationStep.COMPLETE
        var confirmReset by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(step, state.automatic) { scrollState.scrollTo(0) }
        if (setup && !state.automatic) {
            Choices("Режим калибровки", CalibrationMode.entries.map { it.label }, series.mode.label) { label ->
                viewModel.chooseMode(CalibrationMode.entries.first { it.label == label })
            }
        }
        if (series.table) {
            TableGuide(state)
        } else {
            Text("Калибровка  ·  ${step.ordinal + 1} / 4", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(progress = { (step.ordinal + 1) / 4f }, modifier = Modifier.fillMaxWidth())
            Text(when (step) {
                CalibrationStep.SETUP -> if (state.automatic) "Обнуление" else "Подготовьте телефон"
                CalibrationStep.EMPTY -> "Без монет"
                CalibrationStep.LOAD -> "С монетами"
                CalibrationStep.COMPLETE -> "Серия готова"
            }, style = MaterialTheme.typography.headlineSmall)

            if (setup && !state.automatic) {
                Text("Положите телефон экраном вверх. Уберите монеты. Если выбрана карта, оставьте её на экране до конца серии.")
                Choices("Карта", LoadMode.entries.map { it.label }, state.mode.label) { label ->
                    viewModel.configure(LoadMode.entries.first { it.label == label }, state.surface, state.caseType)
                }
                Choices("Чехол", listOf("без чехла", "силикон", "жёсткий", "другой"), state.caseType) {
                    viewModel.configure(state.mode, state.surface, it)
                }
                Choices("Поверхность", listOf("стол", "стекло", "камень", "другая"), state.surface) {
                    viewModel.configure(state.mode, it, state.caseType)
                }
                Text("Одна тара и пять замеров без груза займут около 90 секунд. Вибрация фиксирована на 128 из 255.")
            } else {
                Text("${state.mode.label} · ${state.caseType} · ${state.surface} · 128/255",
                    style = MaterialTheme.typography.bodySmall)
            }

            if (step == CalibrationStep.LOAD && !state.automatic && series.readings.isEmpty()) {
                Text("Выберите одинаковые монеты и положите их в центр. Масса номинальная. Для старых выпусков проверьте вариант.")
                coins.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { coin ->
                            FilterChip(selected = series.coin == coin,
                                onClick = { viewModel.selectCoin(coin, series.count) },
                                label = { Text("${coin.label} · %.2f г".format(coin.mg / 1000.0)) })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton({ viewModel.selectCoin(series.coin, series.count - 1) }, enabled = series.count > 1) { Text("−") }
                    Text("${series.count} шт.")
                    OutlinedButton({ viewModel.selectCoin(series.coin, series.count + 1) }, enabled = series.count < 10) { Text("+") }
                }
            }
            if (!setup) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (step == CalibrationStep.EMPTY) "Тара принята · 0 г"
                            else "${series.count} × ${series.coin.label} · %.2f г".format(series.massMg / 1000.0))
                        Text("Принято ${series.readings.size} из $REPEATS", style = MaterialTheme.typography.titleLarge)
                        LinearProgressIndicator(progress = { series.readings.size.toFloat() / REPEATS }, modifier = Modifier.fillMaxWidth())
                        if (complete) {
                            val mean = series.readings.average()
                            Text("Средний RMS импульса %.4f м/с²".format(mean))
                            state.tare?.let { Text("К таре %+.4f м/с²".format(mean - it.pulseRms)) }
                            Text("Пять повторов одной установки. Масса пока не прогнозируется.")
                        }
                    }
                }
            }
        }
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        when {
            state.automatic -> {
                Text("Не трогайте телефон. Если груз сдвинулся, остановите серию.")
                OutlinedButton(viewModel::stop, Modifier.fillMaxWidth()) { Text("Остановить") }
            }
            complete -> {
                ZipExport(series.ids, series.reverse)
                if (!series.table) OutlinedButton(viewModel::nextLoad, Modifier.fillMaxWidth()) { Text("Другой груз с той же тарой") }
            }
            else -> Button(viewModel::start, Modifier.fillMaxWidth()) {
                Text(when {
                    series.warming -> if (series.warmups == 0) "Начать прогрев" else "Продолжить прогрев"
                    series.reverse && series.readings.isNotEmpty() -> "Продолжить · осталось ${series.target - series.readings.size}"
                    series.reverse && series.checking -> "Монеты сняты · 5 замеров"
                    series.checking -> "Монеты сняты · проверить ноль"
                    series.table && step == CalibrationStep.EMPTY -> "Продолжить без монет"
                    setup -> "Обнулить и проверить 5 раз"
                    series.readings.isNotEmpty() -> "Продолжить · осталось ${REPEATS - series.readings.size}"
                    else -> "Запустить 5 замеров"
                })
            }
        }
        if (!setup && !state.automatic) {
            TextButton({ confirmReset = true }) { Text("Начать заново") }
        }
        if (confirmReset) {
            AlertDialog(onDismissRequest = { confirmReset = false }, title = { Text("Начать заново?") },
                text = { Text("Тара и счётчик сбросятся. Записи останутся в истории.") },
                confirmButton = { TextButton({ confirmReset = false; viewModel.reset() }) { Text("Сбросить") } },
                dismissButton = { TextButton({ confirmReset = false }) { Text("Отмена") } })
        }
        if (series.table && !state.automatic) {
            if (!setup && !complete) ZipExport(series.ids, series.reverse)
            return@Column
        }
        if (!state.automatic && state.result == null) return@Column
        state.tareDeltaRms?.let { Text("Изменение RMS относительно тары: %+.4f м/с²".format(it)) }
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { viewModel.setChartPaused(!state.chartPaused) },
                enabled = state.running && state.phase != TrialPhase.ANALYSIS,
                modifier = Modifier.weight(1f),
            ) { Text(if (state.chartPaused) "Продолжить график" else "Пауза графика") }
            if (state.chartPaused) {
                Text("обновление приостановлено", style = MaterialTheme.typography.bodySmall)
            }
        }

        MotionChart(
            samples = state.chartSamples,
            recordKey = state.chartId,
            baselineRms = state.tareRms,
        )


        state.result?.let { result ->
            ResultCard(result)
        }
    }
}

@Composable
private fun TableGuide(state: ExperimentUiState) {
    val series = state.calibration
    val current = series.load
    val total = series.loads.size
    val finished = series.stats.count { it.zero != null }
    Text("${series.mode.label} · без чехла", style = MaterialTheme.typography.headlineSmall)
    Text("Стол · без карты · центр экрана · амплитуда 128", style = MaterialTheme.typography.bodyMedium)
    if (series.reverse) {
        val accepted = (series.ids.size - 1).coerceAtLeast(0)
        val count = series.stageCount * REPEATS
        LinearProgressIndicator(progress = { accepted.toFloat() / count }, modifier = Modifier.fillMaxWidth())
        val stage = if (series.stage == 0) "Подготовка" else "Шаг ${series.stage} из ${series.stageCount}"
        Text("$stage · $accepted из $count замеров", style = MaterialTheme.typography.labelLarge)
    } else {
        LinearProgressIndicator(progress = { finished.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        Text("Проверено нагрузок  $finished / $total", style = MaterialTheme.typography.labelLarge)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val title = when {
                series.step == CalibrationStep.COMPLETE -> "Калибровка завершена"
                series.warming -> "Прогрев  ${series.warmups + 1} / 2"
                series.step == CalibrationStep.SETUP -> "Обнуление"
                series.checking -> if (state.automatic) "Проверка нуля" else "Снимите все монеты"
                current != null && series.reverse -> "%.2f г".format(current.massMg / 1000.0)
                current != null -> "Нагрузка ${finished + 1} · %.2f г".format(current.massMg / 1000.0)
                else -> "Пустой телефон"
            }
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (current != null) {
                Text(current.description, style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary)
                if (!state.automatic) Text("Разложите этот набор симметрично вокруг центра. Не двигайте монеты по стеклу.")
            }
            if (series.step == CalibrationStep.SETUP && !state.automatic) {
                Text("Снимите чехол. Положите телефон экраном вверх на устойчивый стол. Экран оставьте пустым.")
                Text("Подготовьте 1 × 1 ₽, 3 × 2 ₽, 2 × 5 ₽ и 4 × 10 ₽.")
                Text("Расчёт для современных выпусков по 3, 5, 6 и 5,63 г. Итого 52,52 г.")
                if (series.reverse) {
                    Text("0 → 52,52 → 0 → 22,52 → 0 → 12 → 0 → 5 → 0 г")
                    Text("Два прогрева, тара и первые пять замеров пройдут автоматически. Затем меняйте груз по подсказкам. Около 12 минут плюс время на перекладывание.")
                } else Text("Два прогрева, обнуление и пять пустых замеров пройдут автоматически. Весь маршрут займёт около 20 минут плюс время на перекладывание.")
            }
            if (series.checking) Text(if (series.reverse) "Пять замеров без груза. Телефон оставьте на месте."
                else "Один замер без груза для проверки дрейфа. Телефон оставьте на месте.")
            if (current != null || (series.step == CalibrationStep.EMPTY && series.target > 1)) {
                Text("Принято ${series.readings.size} из $REPEATS")
                LinearProgressIndicator(progress = { series.readings.size.toFloat() / REPEATS },
                    modifier = Modifier.fillMaxWidth())
            }
        }
    }
    series.baseline?.let { base ->
        if (series.reverse) {
            Text("Начальный ноль  %.4f м/с²".format(base))
            series.stats.forEachIndexed { index, stats ->
                val delta = series.localDelta(index)
                if (delta != null) {
                    Text("%.2f г · RMS %.4f · разница %+.4f м/с²".format(
                        series.loads[index].massMg / 1000.0, stats.mean, delta))
                    Text("Ноль после снятия %.4f м/с²".format(stats.zero), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (finished > 0) Text("Разница рассчитана относительно среднего нуля до и после груза.",
                style = MaterialTheme.typography.bodySmall)
            return@let
        }
        Text("Среднее без груза  %.4f м/с²".format(base))
        if (series.step == CalibrationStep.COMPLETE) {
            Text("Масса · RMS ± стандартное отклонение · дрейф нуля", style = MaterialTheme.typography.labelMedium)
        }
        series.stats.forEachIndexed { index, stats ->
            if (index == series.stats.lastIndex || series.step == CalibrationStep.COMPLETE) {
                val drift = stats.zero?.let { "%+.1f%%".format(100 * (it - base) / base) } ?: "ждём ноль"
                Text("%.2f г · %.4f ± %.4f · %s".format(
                    series.loads[index].massMg / 1000.0, stats.mean, stats.spread, drift),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Choices(title: String, options: List<String>, selected: String, choose: (String) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    options.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { label ->
                FilterChip(label == selected, { choose(label) }, { Text(label) }, Modifier.weight(1f))
            }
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
    val r = f.repeatability
    val rows = listOf(
        "Циклов записано" to "${f.cycles.size}",
        "RMS фона" to "%.4f м/с²".format(f.baselineRms),
        "RMS импульса" to "%.4f м/с²".format(f.pulseRms),
        "RMS затухания" to "%.4f м/с²".format(f.decayRms),
        "Разница импульса и фона" to "%.4f м/с²".format(f.deltaRms),
        "Максимум отклика" to "%.4f м/с²".format(f.peak),
        "Пиковая частота" to "%.1f Гц".format(f.peakHz),
        "Энергия после выключения" to "%.6f".format(f.decayEnergy),
        "Скорость затухания" to "%.2f 1/с".format(f.decayRatePerSec),
        "Задержка отклика" to (f.onsetOffsetMs?.let { "%.1f мс".format(it) } ?: "не обнаружен"),
        "Дрейф нуля" to "%.4f м/с²".format(f.baselineDrift),
        "Устойчивость фона (σ)" to "%.4f м/с²".format(f.baselineStd),
        "Разброс RMS между циклами" to "%.4f м/с² (CV %.1f%%)".format(r.pulseRmsStd, r.pulseRmsCv * 100),
        "Разброс пиковой частоты" to "%.2f Гц".format(r.peakHzStd),
        "Разброс максимума отклика" to "%.4f м/с²".format(r.peakStd),
        "Макс. |ax| / |ay| / |az|" to "%.2f / %.2f / %.2f".format(f.maxAbsAx, f.maxAbsAy, f.maxAbsAz),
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
