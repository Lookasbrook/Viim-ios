package com.yamstack.viim.parity

import com.yamstack.viim.network.*
import org.junit.Assert.*
import org.junit.Test

class NetworkStatusPartialTests {
    private class Fake(override var isOnline: Boolean) : NetworkPathMonitor {
        override var statusUpdate: ((Boolean) -> Unit)? = null
        var started = false
        var canceled = false
        override fun start() { started = true }
        override fun cancel() { canceled = true }
        fun emit(value: Boolean) { isOnline = value; statusUpdate?.invoke(value) }
    }
    @Test fun initialOfflineStatusReflectsMonitor() {
        val monitor = Fake(false)
        val service = NetworkStatusService(monitor, false) { it() }
        assertFalse(service.isOnline)
    }
    @Test fun statusUpdatesWhenMonitorChanges() {
        val monitor = Fake(false)
        val service = NetworkStatusService(monitor, false) { it() }
        monitor.emit(true)
        assertTrue(service.isOnline)
    }
    @Test fun monitorStartsWhenRequested() {
        val monitor = Fake(true)
        val service = NetworkStatusService(monitor, true) { it() }
        assertTrue(monitor.started)
        service.close()
        assertTrue(monitor.canceled)
    }
}
