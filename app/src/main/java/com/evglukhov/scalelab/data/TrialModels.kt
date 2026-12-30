package com.evglukhov.scalelab.data

import com.evglukhov.scalelab.experiment.TrialConfig
import com.evglukhov.scalelab.experiment.TrialEvent
import com.evglukhov.scalelab.sensors.CadenceStats
import com.evglukhov.scalelab.sensors.MotionSample
import com.evglukhov.scalelab.signal.ChannelFeatures
import com.evglukhov.scalelab.signal.QualityResult
import org.json.JSONObject

/** Метаданные одной установки предмета (одна папка на установку). */
data class TrialMeta(
    val trialId: String,
    val sessionId: String,
    val deviceId: String,
    val itemId: String?,
    val createdAtEpochMs: Long,
    val deviceModel: String,
    val androidRelease: String,
    val appVersion: String,
    val mode: String,
    val surface: String,
    val caseType: String,
    val position: String,
    val referenceMassMg: Long?,
    val referenceUncertaintyMg: Long?,
    val countdownSec: Int,
    val baselineMs: Long,
    val pulseMs: Long,
    val decayMs: Long,
    val cycles: Int,
    val vibrationAmplitude: Int,
    val interrupted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("schema", "scalelab.trial-meta/1")
        .put("trial_id", trialId)
        .put("session_id", sessionId)
        .put("device_id", deviceId)
        .put("item_id", itemId ?: JSONObject.NULL)
        .put("created_at_epoch_ms", createdAtEpochMs)
        .put("device_model", deviceModel)
        .put("android_release", androidRelease)
        .put("app_version", appVersion)
        .put("mode", mode)
        .put("surface", surface)
        .put("case_type", caseType)
        .put("position", position)
        .put("reference_mass_mg", referenceMassMg ?: JSONObject.NULL)
        .put("reference_uncertainty_mg", referenceUncertaintyMg ?: JSONObject.NULL)
        .put("countdown_sec", countdownSec)
        .put("baseline_ms", baselineMs)
        .put("pulse_ms", pulseMs)
        .put("decay_ms", decayMs)
        .put("cycles", cycles)
        .put("vibration_amplitude", vibrationAmplitude)
        .put("interrupted", interrupted)

    companion object {
        fun fromJson(json: JSONObject): TrialMeta = TrialMeta(
            trialId = json.optString("trial_id"),
            sessionId = json.optString("session_id"),
            deviceId = json.optString("device_id"),
            itemId = json.optString("item_id").takeIf { json.has("item_id") && !json.isNull("item_id") },
            createdAtEpochMs = json.optLong("created_at_epoch_ms"),
            deviceModel = json.optString("device_model"),
            androidRelease = json.optString("android_release"),
            appVersion = json.optString("app_version"),
            mode = json.optString("mode"),
            surface = json.optString("surface"),
            caseType = json.optString("case_type"),
            position = json.optString("position"),
            referenceMassMg = json.optLong("reference_mass_mg").takeIf { json.has("reference_mass_mg") && !json.isNull("reference_mass_mg") },
            referenceUncertaintyMg = json.optLong("reference_uncertainty_mg").takeIf { json.has("reference_uncertainty_mg") && !json.isNull("reference_uncertainty_mg") },
            countdownSec = json.optInt("countdown_sec"),
            baselineMs = json.optLong("baseline_ms"),
            pulseMs = json.optLong("pulse_ms"),
            decayMs = json.optLong("decay_ms"),
            cycles = json.optInt("cycles"),
            vibrationAmplitude = json.optInt("vibration_amplitude"),
            interrupted = json.optBoolean("interrupted", false),
        )

        fun create(
            trialId: String,
            sessionId: String,
            deviceId: String,
            config: TrialConfig,
            createdAtEpochMs: Long,
            deviceModel: String,
            androidRelease: String,
            appVersion: String,
            interrupted: Boolean = false,
        ): TrialMeta = TrialMeta(
            trialId = trialId,
            sessionId = sessionId,
            deviceId = deviceId,
            itemId = null,
            createdAtEpochMs = createdAtEpochMs,
            deviceModel = deviceModel,
            androidRelease = androidRelease,
            appVersion = appVersion,
            mode = config.mode.name,
            surface = config.surface,
            caseType = config.caseType,
            position = config.position,
            referenceMassMg = config.referenceMassMg,
            referenceUncertaintyMg = config.referenceUncertaintyMg,
            countdownSec = config.countdownSec,
            baselineMs = config.baselineMs,
            pulseMs = config.pulseMs,
            decayMs = config.decayMs,
            cycles = config.cycles,
            vibrationAmplitude = config.vibrationAmplitude,
            interrupted = interrupted,
        )
    }
}

/** Полная запись установки для сохранения на диск. */
data class TrialRecord(
    val meta: TrialMeta,
    val samples: List<MotionSample>,
    val events: List<TrialEvent>,
    val features: ChannelFeatures?,
    val cadence: CadenceStats,
    val quality: QualityResult,
    val isTare: Boolean = false,
    val tareTrialId: String? = null,
    val tareDeltaRms: Double? = null,
    val droppedSamples: Int = 0,
    val placementId: String? = null,
    val repeatNumber: Int? = null,
    val coinCount: Int = 0,
    val coinMassMg: Long? = null,
    val tableRole: String? = null,
    val reverseStage: Int? = null,
    val combination: String? = null,
    val zeroMean: Double? = null,
)

/** Краткая сводка для списка истории. */
data class TrialSummary(
    val trialId: String,
    val createdAtEpochMs: Long,
    val mode: String,
    val referenceMassMg: Long?,
    val qualityFlag: String,
    val ok: Boolean,
    val interrupted: Boolean,
    val peakHz: Double?,
    val deltaRms: Double?,
    val pulseRms: Double?,
)
