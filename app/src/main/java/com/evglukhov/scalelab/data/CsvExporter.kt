package com.evglukhov.scalelab.data

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Экспорт отчёта об устройстве и записей серий (CSV/JSON внутри zip). */
object CsvExporter {

    fun writeDeviceReport(json: String, out: OutputStream) {
        out.write(json.toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /** Упаковывает выбранные серии в zip: <trial_id>/<файлы>. */
    fun writeTrialsZip(repository: TrialRepository, trialIds: List<String>, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            for (trialId in trialIds) {
                val dir = repository.trialDir(trialId)
                if (!dir.isDirectory) continue
                dir.listFiles()?.sortedBy { it.name }?.forEach { file ->
                    if (file.isFile) {
                        zip.putNextEntry(ZipEntry("$trialId/${file.name}"))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
            // Сводная таблица по всем выгружаемым сериям.
            zip.putNextEntry(ZipEntry("summary.csv"))
            val summary = buildString {
                appendLine("trial_id,created_at_epoch_ms,mode,reference_mass_mg,quality_flag,quality_ok,interrupted,peak_hz,delta_rms,pulse_rms")
                for (trialId in trialIds) {
                    val s = repository.loadSummary(trialId) ?: continue
                    appendLine(
                        listOf(
                            s.trialId,
                            s.createdAtEpochMs,
                            s.mode,
                            s.referenceMassMg?.toString() ?: "",
                            s.qualityFlag,
                            s.ok,
                            s.interrupted,
                            s.peakHz?.toString() ?: "",
                            s.deltaRms?.toString() ?: "",
                            s.pulseRms?.toString() ?: "",
                        ).joinToString(","),
                    )
                }
            }
            zip.write(summary.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        out.flush()
    }

    fun defaultFileName(prefix: String, timestampMs: Long): String = "${prefix}_$timestampMs.zip"

    fun trialDirFor(repository: TrialRepository, trialId: String): File = repository.trialDir(trialId)
}
