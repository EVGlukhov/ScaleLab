package com.evglukhov.scalelab.ui.experiment

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.evglukhov.scalelab.data.DeviceIdentity
import com.evglukhov.scalelab.data.TrialMeta
import com.evglukhov.scalelab.data.TrialRecord
import com.evglukhov.scalelab.data.TrialRepository
import com.evglukhov.scalelab.experiment.ExperimentRunner
import com.evglukhov.scalelab.experiment.FailureReason
import com.evglukhov.scalelab.experiment.LoadMode
import com.evglukhov.scalelab.experiment.RunOutput
import com.evglukhov.scalelab.experiment.TrialConfig
import com.evglukhov.scalelab.experiment.TrialPhase
import com.evglukhov.scalelab.experiment.TrialProgress
import com.evglukhov.scalelab.sensors.CadenceStats
import com.evglukhov.scalelab.sensors.MotionRecorder
import com.evglukhov.scalelab.sensors.MotionSample
import com.evglukhov.scalelab.signal.ChannelFeatures
import com.evglukhov.scalelab.signal.FeatureExtractor
import com.evglukhov.scalelab.signal.QualityCheck
import com.evglukhov.scalelab.signal.QualityFlag
import com.evglukhov.scalelab.signal.QualityResult
import com.evglukhov.scalelab.vibration.VibrationController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong
import kotlin.math.sqrt

data class TrialResultUi(
    val trialId: String,
    val features: ChannelFeatures?,
    val quality: QualityResult,
    val cadence: CadenceStats,
    val interrupted: Boolean,
)

data class ExperimentUiState(
    val mode: LoadMode = LoadMode.WITHOUT_CARD,
    val referenceMassText: String = "",
    val uncertaintyText: String = "",
    val surface: String = "стол",
    val caseType: String = "без чехла",
    val position: String = "центр экрана",
    val vibrationAmplitude: Int = 128,
    val phase: TrialPhase = TrialPhase.IDLE,
    val progress: TrialProgress = TrialProgress(TrialPhase.IDLE),
    val chartSamples: List<MotionSample> = emptyList(),
    val taring: Boolean = false,
    val tareRms: Double? = null,
    val tareMean: Double? = null,
    val result: TrialResultUi? = null,
    val failure: FailureReason? = null,
    val message: String? = null,
) {
    val running: Boolean
        get() = phase == TrialPhase.COUNTDOWN || phase == TrialPhase.BASELINE ||
            phase == TrialPhase.PULSE || phase == TrialPhase.DECAY || phase == TrialPhase.ANALYSIS
}

class ExperimentViewModel(application: Application) : AndroidViewModel(application) {

    private val recorder = MotionRecorder(application)
    private val vibration = VibrationController(application)
    private val runner = ExperimentRunner(recorder, vibration)
    private val repository = TrialRepository(File(application.filesDir, "trials"))
    private val sessionId = UUID.randomUUID().toString()
    private val deviceId = DeviceIdentity.deviceId(application)

    private val _state = MutableStateFlow(ExperimentUiState())
    val state: StateFlow<ExperimentUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var pendingInterrupted = false

    fun setMode(mode: LoadMode) = _state.update { it.copy(mode = mode) }

    fun setReferenceMassText(text: String) = _state.update { it.copy(referenceMassText = text) }

    fun setUncertaintyText(text: String) = _state.update { it.copy(uncertaintyText = text) }

    fun setSurface(text: String) = _state.update { it.copy(surface = text) }

    fun setCaseType(text: String) = _state.update { it.copy(caseType = text) }

    fun setPosition(text: String) = _state.update { it.copy(position = text) }

    fun setAmplitude(value: Int) = _state.update { it.copy(vibrationAmplitude = value.coerceIn(1, 255)) }

    fun clearMessage() = _state.update { it.copy(message = null) }

    /** Обнуление: запись покоя и оценка фонового уровня. */
    fun tare() {
        if (job?.isActive == true) return
        _state.update { it.copy(taring = true, message = null) }
        job = viewModelScope.launch {
            val samples = runner.recordQuiet(TARE_MS)
            val magnitudes = samples.map { it.magnitude.toDouble() }
            if (magnitudes.isEmpty()) {
                _state.update { it.copy(taring = false, message = "Не удалось записать фон") }
                return@launch
            }
            val mean = magnitudes.average()
            val rms = sqrt(magnitudes.sumOf { (it - mean) * (it - mean) } / magnitudes.size)
            val message = if (rms > QualityCheck.BASELINE_STD_LIMIT) {
                "Телефон нестабилен: фон %.4f м/с². Проверьте поверхность и повторите".format(rms)
            } else {
                "Обнулено: фон %.4f м/с², отсчётов %d".format(rms, samples.size)
            }
            _state.update {
                it.copy(taring = false, tareMean = mean, tareRms = rms, message = message)
            }
        }
    }

    /** Запуск эксперимента после обратного отсчёта 3 секунды. */
    fun start() {
        if (job?.isActive == true) return
        val config = buildConfig()
        pendingInterrupted = false
        _state.update {
            it.copy(
                phase = TrialPhase.COUNTDOWN,
                progress = TrialProgress(TrialPhase.COUNTDOWN, phaseDurationMs = config.countdownSec * 1_000L),
                chartSamples = emptyList(),
                result = null,
                failure = null,
                message = null,
            )
        }
        job = viewModelScope.launch {
            val chartJob = launch {
                while (isActive) {
                    _state.update { it.copy(chartSamples = recorder.latest(CHART_POINTS)) }
                    delay(CHART_INTERVAL_MS)
                }
            }
            var output: RunOutput? = null
            try {
                output = runner.run(config) { progress ->
                    _state.update { it.copy(phase = progress.phase, progress = progress) }
                }
            } catch (_: CancellationException) {
                // Отмена обработана внутри runner.run; сюда попадаем только при отмене вне фаз.
            } finally {
                chartJob.cancel()
            }
            val finalOutput = output ?: RunOutput(
                emptyList(),
                emptyList(),
                CadenceStats(0, 0.0, 0.0, 0.0, 0.0, 0.0, 0),
                cancelled = true,
                failure = FailureReason.CANCELLED,
            )
            withContext(NonCancellable + Dispatchers.IO) {
                finish(config, finalOutput)
            }
        }
    }

    /** Остановка пользователем. */
    fun stop() {
        pendingInterrupted = false
        job?.cancel()
    }

    /** Приложение свёрнуто: эксперимент останавливается, запуск помечается прерванным. */
    fun onAppBackgrounded() {
        if (job?.isActive == true) {
            pendingInterrupted = true
            job?.cancel()
        }
    }

    private fun finish(config: TrialConfig, output: RunOutput) {
        val interrupted = output.cancelled || pendingInterrupted
        if (output.failure != null && output.failure != FailureReason.CANCELLED) {
            _state.update {
                it.copy(phase = TrialPhase.FAILED, failure = output.failure, message = output.failure.message)
            }
            return
        }
        val samples = output.samples
        if (samples.isEmpty()) {
            val reason = when {
                pendingInterrupted -> FailureReason.INTERRUPTED
                output.cancelled -> FailureReason.CANCELLED
                else -> FailureReason.NO_DATA
            }
            _state.update {
                it.copy(phase = TrialPhase.FAILED, failure = reason, message = reason.message)
            }
            return
        }

        val vibrationStartNs = output.events.firstOrNull { it.event == "VIBRATION_START" }?.timestampNs
        val features = FeatureExtractor.extract(samples, vibrationStartNs)
        val quality = if (interrupted) {
            val reason = if (pendingInterrupted) FailureReason.INTERRUPTED.message else FailureReason.CANCELLED.message
            QualityResult(false, QualityFlag.INTERRUPTED, reason)
        } else {
            QualityCheck.check(features, output.cadence, recorder.maxRange)
        }

        val trialId = newTrialId()
        val app = getApplication<Application>()
        val appVersion = try {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
        val meta = TrialMeta.create(
            trialId = trialId,
            sessionId = sessionId,
            deviceId = deviceId,
            config = config,
            createdAtEpochMs = System.currentTimeMillis(),
            deviceModel = Build.MODEL,
            androidRelease = Build.VERSION.RELEASE,
            appVersion = appVersion,
            interrupted = interrupted,
        )
        val record = TrialRecord(
            meta = meta,
            samples = samples,
            events = output.events,
            features = features,
            cadence = output.cadence,
            quality = quality,
        )
        val saved = try {
            repository.save(record)
            true
        } catch (_: Exception) {
            false
        }

        val failure = when {
            pendingInterrupted -> FailureReason.INTERRUPTED
            output.cancelled -> FailureReason.CANCELLED
            else -> null
        }
        _state.update {
            it.copy(
                phase = if (failure != null) TrialPhase.FAILED else TrialPhase.DONE,
                progress = TrialProgress(if (failure != null) TrialPhase.FAILED else TrialPhase.DONE),
                chartSamples = samples,
                result = TrialResultUi(trialId, features, quality, output.cadence, interrupted),
                failure = failure,
                message = when {
                    !saved -> "Не удалось сохранить запись на устройстве"
                    failure != null -> failure.message
                    quality.ok -> "Запись сохранена: $trialId"
                    else -> quality.reason
                },
            )
        }
    }

    private fun buildConfig(): TrialConfig {
        val massMg = parseGramsToMg(_state.value.referenceMassText)
        val uncertaintyMg = parseMg(_state.value.uncertaintyText)
        val s = _state.value
        return TrialConfig(
            mode = s.mode,
            referenceMassMg = massMg,
            referenceUncertaintyMg = uncertaintyMg,
            surface = s.surface,
            caseType = s.caseType,
            position = s.position,
            vibrationAmplitude = s.vibrationAmplitude,
        )
    }

    private fun parseGramsToMg(text: String): Long? {
        val value = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (value < 0.0) return null
        return (value * 1000.0).roundToLong()
    }

    private fun parseMg(text: String): Long? {
        val value = text.trim().replace(',', '.').toLongOrNull() ?: return null
        if (value < 0L) return null
        return value
    }

    private fun newTrialId(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val suffix = (System.nanoTime() and 0xFFFF).toString(16).padStart(4, '0')
        return "trial_${stamp}_$suffix"
    }

    override fun onCleared() {
        super.onCleared()
        job?.cancel()
        vibration.stop()
        recorder.stop()
    }

    companion object {
        const val CHART_POINTS = 240
        const val CHART_INTERVAL_MS = 50L
        const val TARE_MS = 2_000L
    }
}
