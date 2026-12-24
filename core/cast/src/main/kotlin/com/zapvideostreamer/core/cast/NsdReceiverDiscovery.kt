package com.zapvideostreamer.core.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

@Suppress("DEPRECATION", "ReturnCount", "TooManyFunctions")
class NsdReceiverDiscovery(
    context: Context,
    private val serviceType: String = CastDiscoveryConstants.NSD_SERVICE_TYPE,
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(NsdManager::class.java)
    private val lock = Any()
    private val discovered = linkedMapOf<String, DiscoveredReceiver>()
    private val serviceNameToId = linkedMapOf<String, String>()
    private val pendingResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var discovering = false
    private val _receivers = MutableStateFlow<List<DiscoveredReceiver>>(emptyList())
    val receivers: StateFlow<List<DiscoveredReceiver>> = _receivers.asStateFlow()

    private val discoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    if (pendingResolve.size < MAX_PENDING_RESOLVES) pendingResolve.addLast(serviceInfo)
                }
                resolveNext()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    val id = serviceNameToId.remove(serviceInfo.serviceName)
                    if (id != null) discovered.remove(id)
                    publishLocked()
                }
            }

            override fun onDiscoveryStopped(serviceType: String?) = Unit

            override fun onStartDiscoveryFailed(
                serviceType: String?,
                errorCode: Int,
            ) {
                synchronized(lock) {
                    discovering = false
                }
            }

            override fun onStopDiscoveryFailed(
                serviceType: String?,
                errorCode: Int,
            ) = Unit
        }

    private val resolveListener =
        object : NsdManager.ResolveListener {
            override fun onResolveFailed(
                serviceInfo: NsdServiceInfo,
                errorCode: Int,
            ) {
                synchronized(lock) {
                    resolving = false
                }
                resolveNext()
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                handleResolved(serviceInfo)
                synchronized(lock) {
                    resolving = false
                }
                resolveNext()
            }
        }

    fun start() {
        val manager = nsdManager ?: return
        synchronized(lock) {
            if (discovering) return
            discovering = true
        }
        if (runCatching {
                manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            }.isFailure
        ) {
            synchronized(lock) {
                discovering = false
            }
        }
    }

    fun stop() {
        val manager = nsdManager ?: return
        synchronized(lock) {
            if (!discovering) return
            discovering = false
            pendingResolve.clear()
            discovered.clear()
            serviceNameToId.clear()
            publishLocked()
        }
        ignoreCastFailure { manager.stopServiceDiscovery(discoveryListener) }
    }

    override fun close() {
        stop()
    }

    private fun resolveNext() {
        val manager = nsdManager ?: return
        val next =
            synchronized(lock) {
                if (resolving || pendingResolve.isEmpty()) return
                resolving = true
                pendingResolve.removeFirst()
            }
        if (runCatching { manager.resolveService(next, resolveListener) }.isFailure) {
            synchronized(lock) {
                resolving = false
            }
            resolveNext()
        }
    }

    private fun handleResolved(serviceInfo: NsdServiceInfo) {
        val host = serviceInfo.host?.hostAddress ?: return
        if (serviceInfo.port !in 1..65535) return
        val attributes = serviceInfo.attributes.orEmpty().mapValues { (_, bytes) -> String(bytes, Charsets.UTF_8) }
        val id = attributes["id"]?.takeIf { it.isNotBlank() } ?: serviceInfo.serviceName
        val name = attributes["name"]?.takeIf { it.isNotBlank() } ?: serviceInfo.serviceName
        val receiver =
            DiscoveredReceiver(
                id = id,
                name = name,
                host = host,
                port = serviceInfo.port,
                protocolVersion = attributes["protocol"]?.toIntOrNull() ?: CastProtocol.VERSION,
                pairingRequired = attributes["pairingRequired"]?.toBooleanStrictOrNull() ?: true,
                source = DiscoverySource.NSD,
                lastSeenMillis = clock(),
            )
        synchronized(lock) {
            discovered[id] = receiver
            serviceNameToId[serviceInfo.serviceName] = id
            publishLocked()
        }
    }

    private fun publishLocked() {
        _receivers.value = discovered.values.sortedBy { it.name.lowercase() }
    }

    companion object {
        private const val MAX_PENDING_RESOLVES = 64
    }
}
