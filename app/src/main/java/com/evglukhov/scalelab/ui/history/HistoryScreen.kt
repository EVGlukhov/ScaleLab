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
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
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
    onRemoved: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    var confirm by rememberSaveable { mutableStateOf(false) }
    if (confirm) {
        val selected = state.selectedTrialId
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text(if (selected == null) "Очистить список?" else "Удалить запись?") },
            text = { Text(if (selected == null) "Старые записи скроются из списка и общего ZIP. Их можно вернуть."
                else "Эту запись нельзя будет восстановить.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    if (selected == null) viewModel.setHidden(true)
                    else {
                        onRemoved(selected)
                        viewModel.delete(selected)
                    }
                }, enabled = !state.loading && !state.exporting) { Text(if (selected == null) "Скрыть" else "Удалить") }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Отмена") } })
    }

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
                onClick = { confirm = true },
                enabled = !state.exporting && !state.loading,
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
                    enabled = state.trials.isNotEmpty() && !state.exporting && !state.loading,
                ) { Text("Экспортировать все") }
            }
        }

        item {
            Row {
                TextButton({ confirm = true }, enabled = state.trials.isNotEmpty() && !state.loading && !state.exporting) {
                    Text("Очистить список")
                }
                if (state.hidden) TextButton({ viewModel.setHidden(false) }, enabled = !state.loading && !state.exporting) {
                    Text("Вернуть скрытые")
                }
            }
        }
        state.exported?.let { item { ShareZip(it) } }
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

@Composable
fun ZipExport(ids: List<String>, reverse: Boolean = false) {
    val prefix = if (reverse) "scalelab_reverse" else "scalelab_calibration"
    val exporter = androidx.lifecycle.viewmodel.compose.viewModel<HistoryViewModel>(key = "calibrationExport")
    val state by exporter.state.collectAsStateWithLifecycle()
    var savedIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            savedIds = ArrayList(ids)
            exporter.export(uri, ids)
        }
    }
    Button(onClick = { launcher.launch("${prefix}_${System.currentTimeMillis()}.zip") },
        modifier = Modifier.fillMaxWidth(), enabled = !state.exporting) {
        Text(if (state.exporting) "Сохранение…" else "Сохранить ZIP · ${ids.size} записей")
    }
    if (savedIds == ids) {
        state.message?.let { Text(it) }
        state.exported?.let { ShareZip(it) }
    }
}

@Composable
private fun ShareZip(uri: Uri) {
    val context = LocalContext.current
    OutlinedButton(onClick = {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri("ScaleLab", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Отправить архив"))
    }, modifier = Modifier.fillMaxWidth()) { Text("Отправить ZIP") }
}
