package com.yamstack.viim.network

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

interface NetworkPathMonitor {
    val isOnline: Boolean
    var statusUpdate: ((Boolean) -> Unit)?
    fun start()
    fun cancel()
}

class AndroidNetworkPathMonitor(private val manager: ConnectivityManager) : NetworkPathMonitor {
    override var statusUpdate: ((Boolean) -> Unit)? = null
    private var started = false
    override val isOnline: Boolean
        get() = manager.activeNetwork?.let { manager.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } == true
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { statusUpdate?.invoke(isOnline) }
        override fun onLost(network: Network) { statusUpdate?.invoke(isOnline) }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { statusUpdate?.invoke(isOnline) }
    }
    override fun start() {
        if (!started) { manager.registerDefaultNetworkCallback(callback); started = true }
    }
    override fun cancel() {
        if (started) { manager.unregisterNetworkCallback(callback); started = false }
    }
}

class NetworkStatusService(
    private val monitor: NetworkPathMonitor,
    startsImmediately: Boolean = true,
    private val delivery: (() -> Unit) -> Unit = { action -> Handler(Looper.getMainLooper()).post(action) }
) : AutoCloseable {
    @Volatile var isOnline: Boolean = monitor.isOnline
        private set
    var onStatusChanged: ((Boolean) -> Unit)? = null
    init {
        monitor.statusUpdate = { online -> delivery { isOnline = online; onStatusChanged?.invoke(online) } }
        if (startsImmediately) monitor.start()
    }
    override fun close() { monitor.statusUpdate = null; monitor.cancel() }
}
