package com.mastersoft.velocast.host.status

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.UUID

/**
 * Generates and persists a stable anonymous device ID for `_velocast._tcp` mDNS advertisement
 * (`S09`). Never reads hardware IMEI/serial and never stores secrets.
 */
class HostDeviceIdStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    fun getOrCreateDeviceId(): String = synchronized(prefs) {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) {
            return existing
        }
        val generated = UUID.randomUUID().toString()
        prefs.edit { putString(KEY_DEVICE_ID, generated) }
        generated
    }

    companion object {
        const val PREFS_NAME = "velocast_host_device_id"
        private const val KEY_DEVICE_ID = "device_id"
    }
}
