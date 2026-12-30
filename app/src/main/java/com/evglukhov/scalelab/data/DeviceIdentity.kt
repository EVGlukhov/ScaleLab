package com.evglukhov.scalelab.data

import android.content.Context
import java.util.UUID

/** Случайный идентификатор установки приложения. Не является постоянным идентификатором устройства. */
object DeviceIdentity {

    private const val PREFS = "scalelab_prefs"
    private const val KEY_DEVICE_ID = "device_id"

    fun deviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (existing != null) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }
}
