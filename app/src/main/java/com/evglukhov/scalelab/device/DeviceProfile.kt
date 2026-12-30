package com.evglukhov.scalelab.device

import org.json.JSONArray
import org.json.JSONObject

/** Описание одного датчика, полученное от SensorManager. */
data class SensorInfo(
    val name: String,
    val type: Int,
    val typeName: String,
    val vendor: String,
    val version: Int,
    val maxRange: Float,
    val resolution: Float,
    val minDelayUs: Int,
    val powerMa: Float,
)

/** Возможности вибромотора. */
data class VibrationInfo(
    val supported: Boolean,
    val amplitudeControl: Boolean,
)

/** Сведения об аудио: маршрут вывода и доступные режимы записи. */
data class AudioInfo(
    val outputRoute: String,
    val nativeOutputSampleRate: Int,
    /** null — состояние неизвестно, нужен доступ к микрофону. */
    val unprocessedSupported: Boolean?,
    val voiceRecognitionSupported: Boolean?,
)

/** Профиль устройства без постоянных идентификаторов (IMEI, серийный номер и т.п.). */
data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val appVersion: String,
    val accelerometer: SensorInfo?,
    val gyroscope: SensorInfo?,
    val barometer: SensorInfo?,
    val sensors: List<SensorInfo>,
    val vibration: VibrationInfo,
    val audio: AudioInfo,
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("schema", "scalelab.device-profile/1")
        root.put("manufacturer", manufacturer)
        root.put("model", model)
        root.put("android_release", androidRelease)
        root.put("sdk_int", sdkInt)
        root.put("app_version", appVersion)

        val sensorsJson = JSONArray()
        sensors.forEach { sensorsJson.put(it.toJson()) }
        root.put("sensors", sensorsJson)

        root.put("accelerometer_present", accelerometer != null)
        root.put("gyroscope_present", gyroscope != null)
        root.put("barometer_present", barometer != null)

        root.put(
            "vibration",
            JSONObject()
                .put("supported", vibration.supported)
                .put("amplitude_control", vibration.amplitudeControl),
        )

        root.put(
            "audio",
            JSONObject()
                .put("output_route", audio.outputRoute)
                .put("native_output_sample_rate", audio.nativeOutputSampleRate)
                .put("unprocessed_source_supported", audio.unprocessedSupported ?: JSONObject.NULL)
                .put("voice_recognition_source_supported", audio.voiceRecognitionSupported ?: JSONObject.NULL),
        )
        return root.toString(2)
    }
}

private fun SensorInfo.toJson(): JSONObject = JSONObject()
    .put("name", name)
    .put("type", type)
    .put("type_name", typeName)
    .put("vendor", vendor)
    .put("version", version)
    .put("max_range", maxRange.toDouble())
    .put("resolution", resolution.toDouble())
    .put("min_delay_us", minDelayUs)
    .put("power_ma", powerMa.toDouble())
