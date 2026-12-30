package com.evglukhov.scalelab.vibration

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Управление вибромотором. На API 31+ используется VibratorManager, на API 26–30 — Vibrator. */
class VibrationController(context: Context) : VibrationOutput {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
            ?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    override val isSupported: Boolean get() = vibrator?.hasVibrator() == true

    override val hasAmplitudeControl: Boolean get() = isSupported && vibrator?.hasAmplitudeControl() == true

    /**
     * Подаёт одиночный импульс. Амплитуда 1..255 применяется только при поддержке
     * управления амплитудой, иначе используется амплитуда по умолчанию.
     */
    override fun pulse(durationMs: Long, amplitude: Int): Boolean {
        val v = vibrator ?: return false
        if (!v.hasVibrator()) return false
        val amp = if (v.hasAmplitudeControl()) {
            amplitude.coerceIn(1, 255)
        } else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }
        return try {
            v.vibrate(VibrationEffect.createOneShot(durationMs.coerceAtLeast(1L), amp))
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun stop() {
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
    }
}
