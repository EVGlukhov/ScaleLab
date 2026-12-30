package com.evglukhov.scalelab.ui.diagnostics

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.evglukhov.scalelab.data.CsvExporter
import com.evglukhov.scalelab.device.DeviceProbe
import com.evglukhov.scalelab.device.DeviceProfile
import com.evglukhov.scalelab.experiment.ExperimentRunner
import com.evglukhov.scalelab.sensors.Cadence
import com.evglukhov.scalelab.sensors.CadenceStats
import com.evglukhov.scalelab.sensors.MotionRecorder
import com.evglukhov.scalelab.vibration.VibrationController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class DiagnosticsUiState(
    val profile: DeviceProfile? = null,
    val measuringCadence: Boolean = false,
    val cadenceProgress: Float = 0f,
    val cadence: CadenceStats? = null,
    val audioPermissionGranted: Boolean = false,
    val message: String? = null,
)

class DiagnosticsViewModel(application: Application) : AndroidViewModel(application) {

    private val probe = DeviceProbe(application)
    private val recorder = MotionRecorder(application)
    private val vibration = VibrationController(application)
    private val runner = ExperimentRunner(recorder, vibration)

    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    private var measureJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        _state.update {
            it.copy(
                profile = probe.profile(),
                audioPermissionGranted = hasAudioPermission(),
            )
        }
    }

    fun onAudioPermissionResult(granted: Boolean) {
        _state.update { it.copy(audioPermissionGranted = granted) }
        refresh()
    }

    private fun hasAudioPermission(): Boolean =
        getApplication<Application>().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Измеряет фактическую частоту акселерометра за 10 секунд по SensorEvent.timestamp. */
    fun measureCadence() {
        if (_state.value.measuringCadence) return
        if (!recorder.isSupported) {
            _state.update { it.copy(message = "Акселерометр недоступен") }
            return
        }
        _state.update { it.copy(measuringCadence = true, cadenceProgress = 0f, cadence = null, message = null) }
        measureJob = viewModelScope.launch {
            val durationMs = 10_000L
            val record = runner.recordQuiet(durationMs) { elapsed ->
                _state.update { it.copy(cadenceProgress = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)) }
            }
            if (record.cancelled) {
                _state.update { it.copy(measuringCadence = false, cadenceProgress = 0f) }
                return@launch
            }
            val stats = Cadence.compute(record.samples.map { it.timestampNs })
            _state.update {
                it.copy(
                    measuringCadence = false,
                    cadenceProgress = 1f,
                    cadence = stats,
                    message = if (stats.sampleCount < 2) "Не удалось получить отсчёты" else null,
                )
            }
        }
    }

    fun stopMeasuring() {
        measureJob?.cancel()
        measureJob = null
        _state.update { it.copy(measuringCadence = false, cadenceProgress = 0f) }
    }

    fun testVibration() {
        if (!vibration.isSupported) {
            _state.update { it.copy(message = "Вибромотор недоступен") }
            return
        }
        val ok = vibration.pulse(200, 128)
        _state.update {
            it.copy(message = if (ok) "Подан тестовый импульс 200 мс" else "Не удалось включить вибрацию")
        }
    }

    fun exportReport(uri: Uri) {
        val current = _state.value
        val profile = current.profile ?: probe.profile()
        val report = JSONObject(profile.toJson()).apply {
            current.cadence?.let { cadence ->
                put(
                    "cadence_measurement",
                    JSONObject()
                        .put("sample_count", cadence.sampleCount)
                        .put("duration_sec", cadence.durationSec)
                        .put("median_interval_ms", cadence.medianIntervalMs)
                        .put("p95_interval_ms", cadence.p95IntervalMs)
                        .put("max_gap_ms", cadence.maxGapMs)
                        .put("effective_rate_hz", cadence.effectiveRateHz)
                        .put("gap_count", cadence.gapCount),
                )
            }
        }.toString(2)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        CsvExporter.writeDeviceReport(report, out)
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            }
            _state.update { it.copy(message = if (result) "Отчёт сохранён" else "Не удалось сохранить отчёт") }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    override fun onCleared() {
        super.onCleared()
        vibration.stop()
    }
}
