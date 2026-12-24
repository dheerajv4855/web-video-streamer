package com.zapvideostreamer.core.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

@Suppress("TooManyFunctions")
class NsdReceiverAdvertiser(
    context: Context,
    private val receiverId: String,
    private val receiverName: String,
    private val controlPort: Int,
    private val serviceType: String = CastDiscoveryConstants.NSD_SERVICE_TYPE,
    private val protocolVersion: Int = CastProtocol.VERSION,
    private val pairingRequired: Boolean = true,
) : AutoCloseable {
    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.RegistrationListener? = null

    @Volatile
    private var registered = false

    fun start(onResult: (Boolean) -> Unit = {}) {
        val manager = nsdManager
        if (manager == null || registered) {
            onResult(registered)
            return
        }
        val serviceInfo =
            NsdServiceInfo().apply {
                serviceName = receiverName
                serviceType = this@NsdReceiverAdvertiser.serviceType
                port = controlPort
                setAttribute("id", receiverId)
                setAttribute("name", receiverName)
                setAttribute("protocol", protocolVersion.toString())
                setAttribute("pairingRequired", pairingRequired.toString())
            }
        val registrationListener =
            object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    registered = true
                    onResult(true)
                }

                override fun onRegistrationFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    registered = false
                    listener = null
                    onResult(false)
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                    registered = false
                    listener = null
                }

                override fun onUnregistrationFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    registered = false
                }
            }
        listener = registrationListener
        val registeredResult =
            runCatching {
                manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener)
            }
        if (registeredResult.isFailure) {
            listener = null
            onResult(false)
        }
    }

    fun stop() {
        val manager = nsdManager ?: return
        val current = listener ?: return
        listener = null
        registered = false
        ignoreCastFailure { manager.unregisterService(current) }
    }

    override fun close() {
        stop()
    }
}
