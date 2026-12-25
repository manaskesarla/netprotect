package com.netprotect.app.blackbox

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.firestore.ListenerRegistration
import com.netprotect.app.Backend
import java.net.InetSocketAddress
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "Peers"
private const val SERVICE = "_netprotect._tcp"
private const val PREFIX = "np-"

/** What the household says about one of its phones: who it is, and how fit it is to store copies. */
data class Peer(val deviceId: String, val fingerprint: String, val score: Int)

/** Follows the list of the household's phones. It works from the saved copy while offline. */
class Peers(private val backend: Backend, private val household: String, private val device: String) {
    private val known = ConcurrentHashMap<String, Peer>()
    private var listener: ListenerRegistration? = null

    fun start(fingerprint: String, score: Int) {
        publish(fingerprint, score)
        listener = backend.db.collection("households/$household/peers").addSnapshotListener { snapshot, _ ->
            val found = snapshot?.documents?.associate { d ->
                d.id to Peer(d.id, d.getString("certificate").orEmpty(), d.getLong("score")?.toInt() ?: 0)
            } ?: return@addSnapshotListener
            known.keys.retainAll(found.keys)
            known.putAll(found)
        }
    }

    fun publish(fingerprint: String, score: Int) {
        backend.db.document("households/$household/peers/$device").set(
            mapOf("version" to 1, "certificate" to fingerprint, "score" to score, "at" to Date()),
        ).addOnFailureListener { Log.w(TAG, "The server refused this phone's certificate", it) }
    }

    fun byFingerprint(value: String) = known.values.firstOrNull { it.fingerprint == value && it.deviceId != device }

    fun byId(deviceId: String) = known[deviceId]?.takeIf { it.deviceId != device }

    fun close() {
        listener?.remove()
        listener = null
    }
}

/** Where the other phones are on this Wi-Fi. Tests give the address directly. */
interface Finder {
    fun announce(deviceId: String, port: Int) {}

    /** Device ID to address. */
    fun found(): Map<String, InetSocketAddress>

    fun close() {}
}

/** Local network service discovery. The names are only hints: the certificate decides who is who. */
class NsdFinder(context: Context, private val search: Boolean) : Finder {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val addresses = ConcurrentHashMap<String, InetSocketAddress>()
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var closed = false
    private var own: String? = null
    private var registration: NsdManager.RegistrationListener? = null

    private val discovery = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            if (info.serviceName.startsWith(PREFIX)) main.post { waiting.addLast(info); resolve() }
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            addresses.remove(info.serviceName.removePrefix(PREFIX))
        }
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) {
            Log.w(TAG, "Can't search the network: $code")
        }
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
    }

    init {
        if (search) manager.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, discovery)
    }

    override fun announce(deviceId: String, port: Int) {
        own = deviceId
        val info = NsdServiceInfo().apply {
            serviceName = PREFIX + deviceId
            serviceType = SERVICE
            setPort(port)
        }
        registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
                Log.w(TAG, "Can't be found on the network: $code")
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }.also { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, it) }
    }

    /** Android resolves one name at a time. */
    @Suppress("DEPRECATION")
    private fun resolve() {
        if (resolving || closed) return
        val next = waiting.removeFirstOrNull() ?: return
        resolving = true
        manager.resolveService(next, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) {
                val id = info.serviceName.removePrefix(PREFIX)
                val host = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses.firstOrNull() else info.host
                if (host != null && id != own) addresses[id] = InetSocketAddress(host, info.port)
                main.post { resolving = false; resolve() }
            }
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                main.post { resolving = false; resolve() }
            }
        })
    }

    override fun found(): Map<String, InetSocketAddress> = addresses.toMap()

    override fun close() {
        if (closed) return
        closed = true
        if (search) runCatching { manager.stopServiceDiscovery(discovery) }
        registration?.let { runCatching { manager.unregisterService(it) } }
    }
}
