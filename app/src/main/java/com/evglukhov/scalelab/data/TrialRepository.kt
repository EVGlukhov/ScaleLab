package com.evglukhov.scalelab.data

import com.evglukhov.scalelab.experiment.RecordingPhase
import com.evglukhov.scalelab.experiment.TrialEvent
import com.evglukhov.scalelab.sensors.MotionSample
import com.evglukhov.scalelab.signal.ChannelFeatures
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Хранилище записей внутри приложения: одна папка на установку предмета
 * (meta.json, motion.csv, events.csv, features.csv, result.json).
 */
class TrialRepository(private val rootDir: File) {

    fun trialDir(trialId: String): File = File(rootDir, trialId)

    fun save(record: TrialRecord): File {
        val dir = trialDir(record.meta.trialId)
        dir.mkdirs()
        File(dir, META_FILE).writeText(record.meta.toJson().toString(2))
        writeMotionCsv(File(dir, MOTION_FILE), record.samples)
        writeEventsCsv(File(dir, EVENTS_FILE), record.events)
        writeFeaturesCsv(File(dir, FEATURES_FILE), record.meta.trialId, record.features, record.quality.flag.label)
        File(dir, RESULT_FILE).writeText(buildResultJson(record).toString(2))
        return dir
    }

    fun listTrials(): List<TrialSummary> {
        val dirs = rootDir.listFiles { file -> file.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir -> loadSummary(dir.name) }
            .sortedByDescending { it.createdAtEpochMs }
    }

    fun loadMeta(trialId: String): TrialMeta? {
        val file = File(trialDir(trialId), META_FILE)
        if (!file.exists()) return null
        return try {
            TrialMeta.fromJson(JSONObject(file.readText()))
        } catch (_: Exception) {
            null
        }
    }

    fun loadSummary(trialId: String): TrialSummary? {
        val dir = trialDir(trialId)
        val meta = loadMeta(trialId) ?: return null
        val result = try {
            val file = File(dir, RESULT_FILE)
            if (file.exists()) JSONObject(file.readText()) else null
        } catch (_: Exception) {
            null
        }
        val features = result?.optJSONObject("features")
        return TrialSummary(
            trialId = trialId,
            createdAtEpochMs = meta.createdAtEpochMs,
            mode = meta.mode,
            referenceMassMg = meta.referenceMassMg,
            qualityFlag = result?.optString("quality_flag") ?: "UNKNOWN",
            ok = result?.optBoolean("quality_ok", false) ?: false,
            interrupted = meta.interrupted,
            peakHz = features?.takeIf { it.has("peak_hz") && !it.isNull("peak_hz") }?.optDouble("peak_hz"),
            deltaRms = features?.takeIf { it.has("delta_rms") && !it.isNull("delta_rms") }?.optDouble("delta_rms"),
            pulseRms = features?.takeIf { it.has("pulse_rms") && !it.isNull("pulse_rms") }?.optDouble("pulse_rms"),
        )
    }

    fun loadMotion(trialId: String): List<MotionSample> {
        val file = File(trialDir(trialId), MOTION_FILE)
        if (!file.exists()) return emptyList()
        val samples = ArrayList<MotionSample>()
        try {
            file.bufferedReader().useLines { lines ->
                lines.drop(1).forEach { line ->
                    if (line.isBlank()) return@forEach
                    val parts = line.split(',')
                    if (parts.size < 5) return@forEach
                    val phase = try {
                        RecordingPhase.valueOf(parts[4])
                    } catch (_: IllegalArgumentException) {
                        RecordingPhase.BASELINE
                    }
                    samples += MotionSample(
                        timestampNs = parts[0].toLongOrNull() ?: return@forEach,
                        ax = parts[1].toFloatOrNull() ?: return@forEach,
                        ay = parts[2].toFloatOrNull() ?: return@forEach,
                        az = parts[3].toFloatOrNull() ?: return@forEach,
                        phase = phase,
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return samples
    }

    fun delete(trialId: String): Boolean {
        val dir = trialDir(trialId)
        return dir.exists() && dir.deleteRecursively()
    }

    fun trialIds(): List<String> =
        (rootDir.listFiles { file -> file.isDirectory } ?: emptyArray()).map { it.name }.sorted()

    fun rootDir(): File = rootDir

    private fun writeMotionCsv(file: File, samples: List<MotionSample>) {
        file.bufferedWriter().use { writer ->
            writer.appendLine("timestamp_ns,ax_m_s2,ay_m_s2,az_m_s2,phase")
            for (s in samples) {
                writer.appendLine(
                    "${s.timestampNs},${fmt(s.ax, 6)},${fmt(s.ay, 6)},${fmt(s.az, 6)},${s.phase.name}",
                )
            }
        }
    }

    private fun writeEventsCsv(file: File, events: List<TrialEvent>) {
        file.bufferedWriter().use { writer ->
            writer.appendLine("timestamp_ns,event,amplitude,duration_ms")
            for (e in events) {
                writer.appendLine(
                    "${e.timestampNs},${e.event},${e.amplitude?.toString() ?: ""},${e.durationMs?.toString() ?: ""}",
                )
            }
        }
    }

    private fun writeFeaturesCsv(
        file: File,
        trialId: String,
        features: ChannelFeatures?,
        qualityFlag: String,
    ) {
        file.bufferedWriter().use { writer ->
            writer.appendLine("trial_id,channel,rms,peak_hz,band_energy,quality_flag")
            if (features == null) {
                writer.appendLine("$trialId,accelerometer,,,$qualityFlag")
                return@use
            }
            val bands = features.bands.joinToString(";") { band ->
                "${fmt(band.fromHz, 1)}-${fmt(band.toHz, 1)}:${fmt(band.energy, 8)}"
            }
            writer.appendLine(
                "$trialId,accelerometer,${fmt(features.pulseRms, 8)},${fmt(features.peakHz, 3)},\"$bands\",$qualityFlag",
            )
        }
    }

    private fun buildResultJson(record: TrialRecord): JSONObject {
        val root = JSONObject()
        root.put("schema", "scalelab.trial-result/1")
        root.put("trial_id", record.meta.trialId)
        root.put("model_version", "none")
        root.put("prediction_grams", JSONObject.NULL)
        root.put("quality_flag", record.quality.flag.label)
        root.put("quality_ok", record.quality.ok)
        root.put("quality_reason", record.quality.reason ?: JSONObject.NULL)
        root.put("interrupted", record.meta.interrupted)
        root.put("sample_count", record.samples.size)
        root.put("dropped_samples", 0)
        root.put("cadence", JSONObject()
            .put("median_interval_ms", record.cadence.medianIntervalMs)
            .put("p95_interval_ms", record.cadence.p95IntervalMs)
            .put("max_gap_ms", record.cadence.maxGapMs)
            .put("effective_rate_hz", record.cadence.effectiveRateHz)
            .put("gap_count", record.cadence.gapCount))
        root.put("features", record.features?.let { featuresJson(it) } ?: JSONObject.NULL)
        return root
    }

    private fun featuresJson(f: ChannelFeatures): JSONObject {
        val bands = JSONArray()
        f.bands.forEach { band ->
            bands.put(
                JSONObject()
                    .put("from_hz", band.fromHz)
                    .put("to_hz", band.toHz)
                    .put("energy", band.energy),
            )
        }
        return JSONObject()
            .put("channel", "accelerometer")
            .put("sample_count", f.sampleCount)
            .put("sample_rate_hz", f.sampleRateHz)
            .put("baseline_mean", f.baselineMean)
            .put("baseline_rms", f.baselineRms)
            .put("baseline_std", f.baselineStd)
            .put("pulse_rms", f.pulseRms)
            .put("decay_rms", f.decayRms)
            .put("peak", f.peak)
            .put("max_raw_magnitude", f.maxRawMagnitude)
            .put("peak_hz", f.peakHz)
            .put("band_energy", bands)
            .put("decay_energy", f.decayEnergy)
            .put("decay_rate_per_s", f.decayRatePerSec)
            .put("delta_rms", f.deltaRms)
            .put("onset_offset_ms", f.onsetOffsetMs ?: JSONObject.NULL)
            .put("baseline_drift", f.baselineDrift)
    }

    private fun fmt(value: Float, digits: Int): String = fmt(value.toDouble(), digits)

    private fun fmt(value: Double, digits: Int): String =
        String.format(Locale.US, "%.${digits}f", value)

    companion object {
        const val META_FILE = "meta.json"
        const val MOTION_FILE = "motion.csv"
        const val EVENTS_FILE = "events.csv"
        const val FEATURES_FILE = "features.csv"
        const val RESULT_FILE = "result.json"
    }
}
