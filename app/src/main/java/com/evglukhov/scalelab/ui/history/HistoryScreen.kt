package com.evglukhov.scalelab.ui.history

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.evglukhov.scalelab.data.TrialSummary
import com.evglukhov.scalelab.experiment.LoadMode
import com.evglukhov.scalelab.ui.experiment.MotionChart
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.refresh() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            val ids = state.selectedTrialId?.let { listOf(it) } ?: state.trials.map { it.trialId }
            viewModel.export(uri, ids)
        }
    }

    if (state.selectedTrialId != null) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OutlinedButton(onClick = { viewModel.closeSelection() }) { Text("Назад") }
                OutlinedButton(
                    onClick = { exportLauncher.launch("scalelab_${state.selectedTrialId}.zip") },
                ) { Text("Экспортировать") }
            }

            state.message?.let { message ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(message, modifier = Modifier.padding(12.dp))
                }
            }

            val meta = state.selectedMeta
            val summary = state.selectedSummary
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Серия ${state.selectedTrialId}", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    if (meta != null) {
                        Text("Дата: ${formatDate(meta.createdAtEpochMs)}")
                        Text("Режим: ${modeLabel(meta.mode)}")
                        Text(
                            "Контрольная масса: " +
                                (meta.referenceMassMg?.let { formatMass(it) } ?: "не задана"),
                        )
                        meta.referenceUncertaintyMg?.let { Text("Неопределённость эталона: $it мг") }
                        Text("Поверхность: ${meta.surface}")
                        Text("Чехол: ${meta.caseType}, положение: ${meta.position}")
                        Text("Устройство: ${meta.deviceModel}, Android ${meta.androidRelease}")
                        Text("Фазы: фон ${meta.baselineMs} мс, импульс ${meta.pulseMs} мс, затухание ${meta.decayMs} мс, циклов ${meta.cycles}")
                        Text("Амплитуда вибрации: ${meta.vibrationAmplitude}")
                    }
                    if (summary != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Качество: ${summary.qualityFlag}" + if (summary.ok) " (принято)" else " (отказ)",
                            color = if (summary.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium,
                        )
                        summary.pulseRms?.let { Text("RMS импульса: %.4f м/с²".format(it)) }
                        summary.deltaRms?.let { Text("Изменение относительно тары: %.4f м/с²".format(it)) }
                        summary.peakHz?.let { Text("Пиковая частота: %.1f Гц".format(it)) }
                        if (summary.interrupted) {
                            Text("Запуск помечен как прерванный", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            MotionChart(samples = state.selectedSamples)

            if (state.selectedSamples.isEmpty()) {
                Text("Файл motion.csv не найден или пуст")
            } else {
                Text(
                    "Точек на графике: ${state.selectedSamples.size}. График восстановлен из motion.csv.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Button(
                onClick = { viewModel.delete(state.selectedTrialId!!) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Удалить серию") }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("История", style = MaterialTheme.typography.headlineSmall)
                OutlinedButton(
                    onClick = {
                        val stamp = System.currentTimeMillis()
                        exportLauncher.launch("scalelab_trials_$stamp.zip")
                    },
                    enabled = state.trials.isNotEmpty(),
                ) { Text("Экспортировать все") }
            }
        }

        state.message?.let { message ->
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(message, modifier = Modifier.padding(12.dp))
                }
            }
        }

        if (state.trials.isEmpty()) {
            item {
                Text(
                    if (state.loading) "Загрузка…" else "Серий пока нет. Выполните эксперимент.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            items(state.trials, key = { it.trialId }) { trial ->
                TrialRow(trial, onClick = { viewModel.select(trial.trialId) })
            }
        }
    }
}

@Composable
private fun TrialRow(trial: TrialSummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(formatDate(trial.createdAtEpochMs), fontWeight = FontWeight.Medium)
                Text(
                    if (trial.interrupted) "прервано" else trial.qualityFlag,
                    color = if (trial.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                "${modeLabel(trial.mode)} · масса: ${trial.referenceMassMg?.let { formatMass(it) } ?: "не задана"}",
                style = MaterialTheme.typography.bodySmall,
            )
            trial.deltaRms?.let { delta ->
                Text(
                    "ΔRMS %.4f м/с², пик %.1f Гц".format(delta, trial.peakHz ?: 0.0),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(trial.trialId, style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun formatDate(epochMs: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(epochMs))

private fun formatMass(mg: Long): String =
    if (mg % 1000L == 0L) "${mg / 1000L} г" else "%.3f г".format(Locale.US, mg / 1000.0)

private fun modeLabel(mode: String): String =
    LoadMode.entries.firstOrNull { it.name == mode }?.label ?: mode
