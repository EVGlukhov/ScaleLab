package com.evglukhov.scalelab.ui.history

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.evglukhov.scalelab.data.CsvExporter
import com.evglukhov.scalelab.data.TrialMeta
import com.evglukhov.scalelab.data.TrialRepository
import com.evglukhov.scalelab.data.TrialSummary
import com.evglukhov.scalelab.sensors.MotionSample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class HistoryUiState(
    val trials: List<TrialSummary> = emptyList(),
    val selectedTrialId: String? = null,
    val selectedMeta: TrialMeta? = null,
    val selectedSummary: TrialSummary? = null,
    val selectedSamples: List<MotionSample> = emptyList(),
    val hidden: Boolean = false,
    val loading: Boolean = false,
    val exported: Uri? = null,
    val exporting: Boolean = false,
    val message: String? = null,
)

class HistoryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = TrialRepository(File(application.filesDir, "trials"))

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    private val preferences = application.getSharedPreferences("history", 0)

    fun setHidden(hide: Boolean) {
        val cutoff = if (hide) _state.value.trials.maxOfOrNull { it.createdAtEpochMs } ?: return else 0L
        preferences.edit().putLong("hiddenThrough", cutoff).apply()
        _state.update { it.copy(message = null, exported = null) }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val cutoff = preferences.getLong("hiddenThrough", 0L)
            val trials = withContext(Dispatchers.IO) {
                repository.listTrials().filter { it.createdAtEpochMs > cutoff }
            }
            _state.update { it.copy(trials = trials, hidden = cutoff > 0, loading = false) }
        }
    }

    fun select(trialId: String) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, selectedTrialId = trialId) }
            val (meta, summary, samples) = withContext(Dispatchers.IO) {
                Triple(repository.loadMeta(trialId), repository.loadSummary(trialId), repository.loadMotion(trialId))
            }
            _state.update {
                it.copy(
                    loading = false,
                    selectedMeta = meta,
                    selectedSummary = summary,
                    selectedSamples = samples,
                )
            }
        }
    }

    fun closeSelection() {
        _state.update {
            it.copy(
                selectedTrialId = null,
                selectedMeta = null,
                selectedSummary = null,
                selectedSamples = emptyList(),
            )
        }
    }

    fun delete(trialId: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { repository.delete(trialId) }
            if (_state.value.selectedTrialId == trialId) closeSelection()
            refresh()
            _state.update {
                it.copy(message = if (deleted) "Серия удалена" else "Не удалось удалить серию")
            }
        }
    }

    fun export(uri: Uri, trialIds: List<String>) {
        if (_state.value.exporting) return
        _state.update { it.copy(exporting = true, exported = null, message = null) }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    checkNotNull(getApplication<Application>().contentResolver.openOutputStream(uri)).use { out ->
                        CsvExporter.writeTrialsZip(repository, trialIds, out)
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            }
            _state.update { it.copy(exporting = false, exported = if (ok) uri else null, message = if (ok) "Экспорт завершён" else "Не удалось выполнить экспорт") }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}
