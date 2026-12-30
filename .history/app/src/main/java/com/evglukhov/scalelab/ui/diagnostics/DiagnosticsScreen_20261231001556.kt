package com.evglukhov.scalelab.ui.diagnostics

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.evglukhov.scalelab.device.DeviceProfile
import com.evglukhov.scalelab.device.SensorInfo
import com.evglukhov.scalelab.sensors.CadenceStats

@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) viewModel.exportReport(uri)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onAudioPermissionResult(granted)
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Диагностика", style = MaterialTheme.typography.headlineSmall)
                OutlinedButton(onClick = { viewModel.refresh() }) { Text("Обновить") }
            }
        }

        state.message?.let { message ->
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = message,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        val profile = state.profile
        if (profile == null) {
            item { Text("Сбор сведений об устройстве…") }
        } else {
            item { DeviceCard(profile) }
            item {
                OutlinedButton(
                    onClick = { exportLauncher.launch("scalelab_device_report.json") },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Экспортировать отчёт об устройстве") }
            }
            item {
                AccelerometerCard(
                    profile = profile,
                    measuring = state.measuringCadence,
                    progress = state.cadenceProgress,
                    cadence = state.cadence,
                    onMeasure = { viewModel.measureCadence() },
                    onStop = { viewModel.stopMeasuring() },
                )
            }
            item { VibrationCard(profile, onTest = { viewModel.testVibration() }) }
            item {
                AudioCard(
                    profile = profile,
                    permissionGranted = state.audioPermissionGranted,
                    onRequestPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                )
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Необязательные датчики", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Гироскоп: ${if (profile.gyroscope != null) "Доступен" else "Не поддерживается"}",
                        )
                        Text(
                            "Барометр: ${if (profile.barometer != null) "Доступен" else "Не поддерживается"}",
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Отсутствие необязательного датчика отключает только зависимый эксперимент.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            item {
                Text("Датчики устройства (${profile.sensors.size})", style = MaterialTheme.typography.titleMedium)
            }
            items(profile.sensors, key = { "${it.type}_${it.name}" }) { sensor ->
                SensorRow(sensor)
            }
        }
    }
}

@Composable
private fun DeviceCard(profile: DeviceProfile) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Устройство", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text("${profile.manufacturer} ${profile.model}")
            Text("Android ${profile.androidRelease} (SDK ${profile.sdkInt})")
            Text("Версия приложения: ${profile.appVersion}")
        }
    }
}

@Composable
private fun AccelerometerCard(
    profile: DeviceProfile,
    measuring: Boolean,
    progress: Float,
    cadence: CadenceStats?,
    onMeasure: () -> Unit,
    onStop: () -> Unit,
) {
    val sensor = profile.accelerometer
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Акселерометр", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (sensor == null) {
                StatusLine("Не поддерживается", "Датчик отсутствует на устройстве")
                return@Column
            }
            StatusLine("Доступен", "Стандартный датчик ускорения")
            SensorParams(sensor)
            Spacer(Modifier.height(8.dp))
            Text("Фактическая частота за 10 секунд", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(4.dp))
            if (measuring) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Остановить") }
            } else {
                Button(onClick = onMeasure, modifier = Modifier.fillMaxWidth()) { Text("Измерить частоту") }
            }
            if (cadence != null) {
                Spacer(Modifier.height(8.dp))
                Text("Отсчётов: ${cadence.sampleCount}")
                Text("Медиана интервалов: ${"%.2f".format(cadence.medianIntervalMs)} мс")
                Text("95-й процентиль: ${"%.2f".format(cadence.p95IntervalMs)} мс")
                Text("Самый длинный разрыв: ${"%.2f".format(cadence.maxGapMs)} мс")
                Text("Эффективная частота: ${"%.1f".format(cadence.effectiveRateHz)} Гц")
                Text("Разрывов: ${cadence.gapCount}")
            }
        }
    }
}

@Composable
private fun VibrationCard(profile: DeviceProfile, onTest: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Вибромотор", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (!profile.vibration.supported) {
                StatusLine("Не поддерживается", "Вибрация недоступна")
                return@Column
            }
            StatusLine("Доступен", "Вибрация доступна")
            Text(
                "Управление амплитудой: " +
                    if (profile.vibration.amplitudeControl) "поддерживается" else "не поддерживается (импульс на полной амплитуде)",
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onTest, modifier = Modifier.fillMaxWidth()) { Text("Тестовый импульс 200 мс") }
        }
    }
}

@Composable
private fun AudioCard(
    profile: DeviceProfile,
    permissionGranted: Boolean,
    onRequestPermission: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Аудио", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (!permissionGranted) {
                StatusLine("Нужен доступ", "Запрашивается только перед первым запуском акустики")
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                    Text("Запросить доступ к микрофону")
                }
            } else {
                StatusLine("Доступен", "Разрешение на запись выдано")
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Маршрут вывода: " + when (profile.audio.outputRoute) {
                    "headset" -> "наушники"
                    "bluetooth" -> "Bluetooth"
                    else -> "встроенный динамик"
                },
            )
            if (profile.audio.outputRoute != "speaker") {
                Text(
                    "Подключены наушники — для акустического эксперимента вернитесь к встроенному динамику.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text("Частота вывода по умолчанию: ${profile.audio.nativeOutputSampleRate} Гц")
            Text(
                "Источник UNPROCESSED: " +
                    if (profile.audio.unprocessedSupported) "поддерживается" else "не поддерживается",
            )
            Text(
                "Источник VOICE_RECOGNITION: " +
                    if (profile.audio.voiceRecognitionSupported) "поддерживается" else "не поддерживается",
            )
        }
    }
}

@Composable
private fun StatusLine(status: String, explanation: String) {
    Text(status, fontWeight = FontWeight.Bold)
    Text(explanation, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SensorParams(sensor: SensorInfo) {
    Text("Производитель: ${sensor.vendor}")
    Text("Разрешение: ${sensor.resolution} м/с², диапазон: ±${sensor.maxRange} м/с²")
    Text("Минимальный интервал: ${sensor.minDelayUs} мкс")
}

@Composable
private fun SensorRow(sensor: SensorInfo) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("${sensor.typeName} · ${sensor.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                "vendor=${sensor.vendor}, res=${sensor.resolution}, range=${sensor.maxRange}, minDelay=${sensor.minDelayUs} мкс",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
