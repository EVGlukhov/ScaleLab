package com.evglukhov.scalelab.device

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Vibrator
import android.os.VibratorManager

/** Сбор сведений об устройстве для диагностики и отчёта. */
class DeviceProbe(private val context: Context) {

    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    fun profile(): DeviceProfile {
        val sensors = sensorManager?.getSensorList(Sensor.TYPE_ALL).orEmpty().map { it.toInfo() }
        return DeviceProfile(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = appVersion(),
            accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.toInfo(),
            gyroscope = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.toInfo(),
            barometer = sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE)?.toInfo(),
            sensors = sensors,
            vibration = vibrationInfo(),
            audio = audioInfo(),
        )
    }

    private fun appVersion(): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName ?: "unknown"
    } catch (_: PackageManager.NameNotFoundException) {
        "unknown"
    }

    private fun vibrationInfo(): VibrationInfo {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        val supported = vibrator?.hasVibrator() == true
        val amplitude = supported && vibrator?.hasAmplitudeControl() == true
        return VibrationInfo(supported = supported, amplitudeControl = amplitude)
    }

    private fun audioInfo(): AudioInfo {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val route = when {
            outputs.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET } -> "headset"
            outputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET } -> "bluetooth"
            else -> "speaker"
        }
        return AudioInfo(
            outputRoute = route,
            nativeOutputSampleRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC),
            unprocessedSupported = sourceSupported(MediaRecorder.AudioSource.UNPROCESSED),
            voiceRecognitionSupported = sourceSupported(MediaRecorder.AudioSource.VOICE_RECOGNITION),
        )
    }

    /**
     * Проверяет, что источник записи инициализируется. Без разрешения RECORD_AUDIO
     * состояние неизвестно (null), и приложение не запрашивает доступ само.
     */
    private fun sourceSupported(source: Int): Boolean? {
        val granted = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        return try {
            val buffer = android.media.AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
            )
            if (buffer <= 0) return false
            val record = android.media.AudioRecord(
                source,
                SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                buffer,
            )
            val initialized = record.state == android.media.AudioRecord.STATE_INITIALIZED
            record.release()
            initialized
        } catch (_: Exception) {
            false
        }
    }

    private fun Sensor.toInfo(): SensorInfo = SensorInfo(
        name = name,
        type = type,
        typeName = sensorTypeName(type),
        vendor = vendor,
        version = version,
        maxRange = maximumRange,
        resolution = resolution,
        minDelayUs = minDelay,
        powerMa = power,
    )

    companion object {
        private const val SAMPLE_RATE = 48_000

        fun sensorTypeName(type: Int): String = when (type) {
            Sensor.TYPE_ACCELEROMETER -> "ACCELEROMETER"
            Sensor.TYPE_GYROSCOPE -> "GYROSCOPE"
            Sensor.TYPE_MAGNETIC_FIELD -> "MAGNETIC_FIELD"
            Sensor.TYPE_LIGHT -> "LIGHT"
            Sensor.TYPE_PRESSURE -> "PRESSURE"
            Sensor.TYPE_PROXIMITY -> "PROXIMITY"
            Sensor.TYPE_GRAVITY -> "GRAVITY"
            Sensor.TYPE_LINEAR_ACCELERATION -> "LINEAR_ACCELERATION"
            Sensor.TYPE_ROTATION_VECTOR -> "ROTATION_VECTOR"
            Sensor.TYPE_STEP_COUNTER -> "STEP_COUNTER"
            Sensor.TYPE_STEP_DETECTOR -> "STEP_DETECTOR"
            Sensor.TYPE_SIGNIFICANT_MOTION -> "SIGNIFICANT_MOTION"
            Sensor.TYPE_GAME_ROTATION_VECTOR -> "GAME_ROTATION_VECTOR"
            else -> "TYPE_$type"
        }
    }
}
