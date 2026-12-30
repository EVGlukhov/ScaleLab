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
import com.evglukhov.scalelab.experiment.Calibration
import com.evglukhov.scalelab.experiment.CalibrationStep
import com.evglukhov.scalelab.experiment.CalibrationMode
import com.evglukhov.scalelab.experiment.Coin

data class TrialResultUi(
    val trialId: String,
    val features: ChannelFeatures?,
    val quality: QualityResult,
    val cadence: CadenceStats,
    val interrupted: Boolean,
)

data class VibrationTare(val trialId: String, val pulseRms: Double, val baselineRms: Double)

data class ExperimentUiState(
    val mode: LoadMode = LoadMode.WITHOUT_CARD,
    val calibration: Calibration = Calibration(),
    val automatic: Boolean = false,
    val surface: String = "стол",
    val caseType: String = "без чехла",
    val position: String = "центр экрана",
    val vibrationAmplitude: Int = 128,
    val phase: TrialPhase = TrialPhase.IDLE,
    val progress: TrialProgress = TrialProgress(TrialPhase.IDLE),
    val chartSamples: List<MotionSample> = emptyList(),
    val chartPaused: Boolean = false,
    val taring: Boolean = false,
    val chartId: Long = 0,
    val tare: VibrationTare? = null,
    val tareDeltaRms: Double? = null,
    val result: TrialResultUi? = null,
    val failure: FailureReason? = null,
    val message: String? = null,
) {
    val tareRms: Double? get() = tare?.baselineRms
    val running: Boolean
        get() = phase == TrialPhase.COUNTDOWN || phase == TrialPhase.BASELINE ||
            phase == TrialPhase.PULSE || phase == TrialPhase.DECAY || phase == TrialPhase.ANALYSIS
}

class ExperimentViewModel(application: Application) : AndroidViewModel(application) {

    private val recorder = MotionRecorder(application)
    private val vibration = VibrationController(application)
    private val runner = ExperimentRunner(recorder, vibration)
    private val repository = TrialRepository(File(application.filesDir, "trials"))
    private var sessionId = UUID.randomUUID().toString()
    private val deviceId = DeviceIdentity.deviceId(application)

    private val _state = MutableStateFlow(ExperimentUiState())
    val state: StateFlow<ExperimentUiState> = _state.asStateFlow()

    private var job: Job? = null
    @Volatile
    private var pendingInterrupted = false

    fun chooseMode(mode: CalibrationMode) {
        if (_state.value.automatic || _state.value.calibration.step != CalibrationStep.SETUP) return
        sessionId = UUID.randomUUID().toString()
        _state.value = ExperimentUiState(calibration = Calibration(mode = mode))
    }

    fun configure(mode: LoadMode, surface: String, caseType: String) = _state.update {
        if (it.calibration.table || it.calibration.step != CalibrationStep.SETUP) it
        else it.copy(mode = mode, surface = surface, caseType = caseType)
    }

    fun selectCoin(coin: Coin, count: Int) = _state.update {
        val series = it.calibration
        if (it.automatic || series.step != CalibrationStep.LOAD || series.readings.isNotEmpty()) it
        else it.copy(calibration = series.copy(coin = coin, count = count.coerceIn(1, 10)))
    }

    fun reset() {
        val old = _state.value
        if (old.automatic) return
        sessionId = UUID.randomUUID().toString()
        _state.value = ExperimentUiState(mode = old.mode, surface = old.surface, caseType = old.caseType)
    }

    fun nextLoad() = _state.update {
        if (it.automatic || it.calibration.step != CalibrationStep.COMPLETE) it
        else it.copy(calibration = it.calibration.copy(step = CalibrationStep.LOAD, readings = emptyList()),
            result = null, message = null, tareDeltaRms = null, chartSamples = emptyList())
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    fun setChartPaused(paused: Boolean) = _state.update { it.copy(chartPaused = paused) }

    private var stopAfterSave = false

    fun start() {
        stopAfterSave = false
        if (job?.isCompleted == false || _state.value.calibration.step == CalibrationStep.COMPLETE) return
        pendingInterrupted = false
        job = viewModelScope.launch {
            _state.update { it.copy(automatic = true) }
            try {
                while (isActive) {
                    val current = _state.value
                    val series = current.calibration
                    val isTare = series.step == CalibrationStep.SETUP
                    val config = TrialConfig(
                        mode = current.mode,
                        surface = current.surface,
                        caseType = current.caseType,
                        position = current.position,
                        vibrationAmplitude = current.vibrationAmplitude,
                        referenceMassMg = if (isTare) 0L else series.massMg,
                    )
                    runOnce(config, isTare, current.tare)
                    val finished = _state.value
                    val result = finished.result ?: break
                    val features = result.features ?: break
                    if (finished.failure != null || !result.quality.ok) break
                    if (series.warming) {
                        _state.update { it.copy(calibration = series.copy(warmups = series.warmups + 1),
                            tare = null, message = null) }
                        if (stopAfterSave) break
                        continue
                    }
                    val next = if (isTare) series.copy(
                        step = CalibrationStep.EMPTY, ids = listOf(result.trialId),
                    ) else series.accepted(result.trialId, features.pulseRms)
                    _state.update {
                        val base = next.baseline
                        val reference = if (base != null && series.baseline == null)
                            it.tare?.copy(pulseRms = base) else it.tare
                        it.copy(calibration = next, message = null, tare = reference)
                    }
                    if (stopAfterSave || (!isTare && next.step != series.step)) break
                }
            } finally {
                _state.update { it.copy(automatic = false) }
            }
        }
    }

    private suspend fun runOnce(config: TrialConfig, isTare: Boolean, reference: VibrationTare?) {
        _state.update {
            it.copy(
                phase = TrialPhase.COUNTDOWN,
                progress = TrialProgress(TrialPhase.COUNTDOWN, phaseDurationMs = config.countdownSec * 1_000L),
                chartSamples = emptyList(),
                chartId = it.chartId + 1,
                chartPaused = false,
                taring = isTare,
                tare = reference,
                tareDeltaRms = null,
                result = null,
                failure = null,
                message = null,
            )
        }
        kotlinx.coroutines.coroutineScope {
            val chartJob = launch {
                while (isActive) {
                    if (!_state.value.chartPaused) {
                        _state.update { it.copy(chartSamples = recorder.latest(CHART_POINTS)) }
                    }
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
            _state.update { it.copy(phase = TrialPhase.ANALYSIS, progress = TrialProgress(TrialPhase.ANALYSIS)) }
            withContext(NonCancellable + Dispatchers.IO) {
                finish(config, finalOutput, isTare, reference)
            }
        }
    }

    /** Остановка пользователем. */
    fun stop() {
        if (!_state.value.automatic) return
        if (_state.value.phase == TrialPhase.ANALYSIS) {
            stopAfterSave = true
            return
        }
        pendingInterrupted = false
        job?.cancel()
    }

    /** Приложение свёрнуто: эксперимент останавливается, запуск помечается прерванным. */
    fun onAppBackgrounded() {
        if (job?.isActive == true) {
            if (_state.value.phase == TrialPhase.ANALYSIS) stopAfterSave = true
            else {
                pendingInterrupted = true
                job?.cancel()
            }
        }
    }

    private fun finish(config: TrialConfig, output: RunOutput, isTare: Boolean, reference: VibrationTare?) {
        val interrupted = output.cancelled || pendingInterrupted
        if (output.failure != null && output.failure != FailureReason.CANCELLED) {
            _state.update {
                it.copy(taring = false, phase = TrialPhase.FAILED, failure = output.failure, message = output.failure.message)
            }
            return
        }
        val samples = output.samples
        if (samples.isEmpty()) {
            // Запись не начиналась или пуста: пустую установку в историю не сохраняем.
            val reason = when {
                pendingInterrupted -> FailureReason.INTERRUPTED
                output.cancelled -> FailureReason.CANCELLED
                else -> FailureReason.NO_DATA
            }
            val message = if (reason == FailureReason.CANCELLED) {
                "Эксперимент прерван до начала записи: данные не сохранены"
            } else {
                reason.message
            }
            _state.update {
                it.copy(taring = false, phase = TrialPhase.FAILED, failure = reason, message = message)
            }
            return
        }

        // Метки команд вибрации идут в порядке циклов — по ним считается задержка отклика в каждом цикле.
        val vibrationStartsNs = output.events
            .filter { it.event == "VIBRATION_START" }
            .map { it.timestampNs }
        val features = FeatureExtractor.extract(samples, vibrationStartsNs)
        val quality = if (interrupted) {
            val reason = if (pendingInterrupted) FailureReason.INTERRUPTED.message else FailureReason.CANCELLED.message
            QualityResult(false, QualityFlag.INTERRUPTED, reason)
        } else {
            QualityCheck.check(features, output.cadence, recorder.maxRange, config = config)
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
        val delta = if (quality.ok && features != null && reference != null)
            features.pulseRms - reference.pulseRms else null
        val series = _state.value.calibration
        val loaded = series.step == CalibrationStep.LOAD
        // Группируем повторы без перекладывания груза по первой принятой записи.
        val placement = if (series.readings.isEmpty()) trialId else series.ids[series.ids.size - series.readings.size]
        val record = TrialRecord(
            placementId = placement,
            repeatNumber = if (isTare) null else series.readings.size + 1,
            coinCount = series.load?.counts?.sum() ?: if (loaded) series.count else 0,
            coinMassMg = if (series.table) series.load?.counts?.zip(com.evglukhov.scalelab.experiment.coins)
                ?.singleOrNull { it.first > 0 }?.second?.mg else if (loaded) series.coin.mg else null,
            tableRole = if (series.table) series.role else null,
            reverseStage = if (series.reverse) series.stage else null,
            combination = series.load?.description,
            zeroMean = series.baseline,
            isTare = isTare && !series.warming,
            tareTrialId = reference?.trialId,
            tareDeltaRms = delta,
            droppedSamples = recorder.droppedCount(),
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
            !saved -> FailureReason.SAVE_FAILED
            pendingInterrupted -> FailureReason.INTERRUPTED
            output.cancelled -> FailureReason.CANCELLED
            !quality.ok -> FailureReason.QUALITY
            else -> null
        }
        _state.update {
            it.copy(
                phase = if (failure != null) TrialPhase.FAILED else TrialPhase.DONE,
                progress = TrialProgress(if (failure != null) TrialPhase.FAILED else TrialPhase.DONE),
                chartSamples = samples,
                chartPaused = false,
                taring = false,
                tare = if (isTare && saved && quality.ok && features != null)
                    VibrationTare(trialId, features.pulseRms, features.baselineRms) else reference,
                tareDeltaRms = delta,
                result = TrialResultUi(trialId, features, quality, output.cadence, interrupted),
                failure = failure,
                message = when {
                    failure == FailureReason.QUALITY -> quality.reason
                    failure != null -> failure.message
                    quality.ok && isTare -> "Тара сохранена. Разместите груз и запустите измерение."
                    quality.ok -> "Запись сохранена: $trialId"
                    else -> quality.reason
                },
            )
        }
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
    }
}
