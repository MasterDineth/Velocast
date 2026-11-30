package com.mastersoft.velocast.launcher.shizuku

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import java.io.Closeable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Publishes and withdraws the Host-started server over mDNS (`_velocast._tcp`). */
interface ServerAdvertiser : Closeable {
    val isAdvertising: StateFlow<Boolean>
    val currentRecord: StateFlow<VeloCastDiscoveryRecord?>

    fun startAdvertising(port: Int, record: VeloCastDiscoveryRecord)

    fun stopAdvertising()

    override fun close() {
        stopAdvertising()
    }
}

/** No-op [ServerAdvertiser] used when mDNS advertisement is disabled or injected in tests. */
object NoOpServerAdvertiser : ServerAdvertiser {
    private val advertisingState = MutableStateFlow(false)
    private val recordState = MutableStateFlow<VeloCastDiscoveryRecord?>(null)

    override val isAdvertising: StateFlow<Boolean> = advertisingState.asStateFlow()
    override val currentRecord: StateFlow<VeloCastDiscoveryRecord?> = recordState.asStateFlow()

    override fun startAdvertising(port: Int, record: VeloCastDiscoveryRecord) = Unit

    override fun stopAdvertising() = Unit
}

/**
 * Advertises a running Host-started server via Android [NsdManager] as `_velocast._tcp` with TXT
 * attributes (`id`, `pv`, and optional `m`).
 */
class AndroidNsdServiceAdvertiser(context: Context) : ServerAdvertiser {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val _isAdvertising = MutableStateFlow(false)
    private val _currentRecord = MutableStateFlow<VeloCastDiscoveryRecord?>(null)

    override val isAdvertising: StateFlow<Boolean> = _isAdvertising.asStateFlow()
    override val currentRecord: StateFlow<VeloCastDiscoveryRecord?> = _currentRecord.asStateFlow()

    private var activeListener: NsdManager.RegistrationListener? = null

    override fun startAdvertising(port: Int, record: VeloCastDiscoveryRecord) {
        require(port in MIN_PORT..MAX_PORT) { "port must be in $MIN_PORT..$MAX_PORT, got $port" }
        val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            Log.w(TAG, "NsdManager unavailable; skipping _velocast._tcp advertisement")
            return
        }

        synchronized(lock) {
            unregisterLocked(nsdManager)

            val serviceInfo = NsdServiceInfo().apply {
                serviceName = record.suggestedServiceName()
                serviceType = VeloCastDiscoveryRecord.SERVICE_TYPE
                setPort(port)
                for ((key, value) in record.toTxtStringMap()) {
                    setAttribute(key, value)
                }
            }

            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(registeredInfo: NsdServiceInfo?) {
                    _isAdvertising.value = true
                    _currentRecord.value = record
                    Log.i(
                        TAG,
                        "Advertising ${VeloCastDiscoveryRecord.SERVICE_TYPE} on port $port " +
                            "(pv=${record.protocolVersion})"
                    )
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    Log.w(TAG, "mDNS registration failed (code=$errorCode)")
                    synchronized(lock) {
                        if (activeListener === this) {
                            activeListener = null
                            _isAdvertising.value = false
                            _currentRecord.value = null
                        }
                    }
                }

                override fun onServiceUnregistered(unregisteredInfo: NsdServiceInfo?) {
                    synchronized(lock) {
                        if (activeListener === this) {
                            activeListener = null
                            _isAdvertising.value = false
                            _currentRecord.value = null
                        }
                    }
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    Log.d(TAG, "mDNS unregistration failed (code=$errorCode)")
                }
            }

            activeListener = listener
            _currentRecord.value = record
            try {
                nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: IllegalArgumentException) {
                activeListener = null
                _isAdvertising.value = false
                _currentRecord.value = null
                Log.w(TAG, "Failed registering _velocast._tcp mDNS service", e)
            } catch (e: SecurityException) {
                activeListener = null
                _isAdvertising.value = false
                _currentRecord.value = null
                Log.w(TAG, "mDNS registration denied", e)
            }
        }
    }

    override fun stopAdvertising() {
        val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        synchronized(lock) {
            unregisterLocked(nsdManager)
        }
    }

    private fun unregisterLocked(nsdManager: NsdManager) {
        val existing = activeListener ?: return
        activeListener = null
        _isAdvertising.value = false
        _currentRecord.value = null
        try {
            nsdManager.unregisterService(existing)
        } catch (e: IllegalArgumentException) {
            Log.d(TAG, "Ignoring already-unregistered mDNS listener", e)
        }
    }

    private companion object {
        const val TAG = "VeloCastAdvertiser"
        const val MIN_PORT = 1
        const val MAX_PORT = 65_535
    }
}
