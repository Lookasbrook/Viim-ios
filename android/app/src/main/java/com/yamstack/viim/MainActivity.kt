package com.yamstack.viim

import android.content.Context
import android.net.ConnectivityManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.CarburantFeatureFlags
import com.yamstack.viim.location.LocationPermissionState
import com.yamstack.viim.location.LocationTrackingService
import com.yamstack.viim.network.AndroidNetworkPathMonitor
import com.yamstack.viim.network.NetworkStatusService
import com.yamstack.viim.onboarding.OnboardingScreen
import com.yamstack.viim.safety.LocationReadiness
import com.yamstack.viim.safety.ProtectionReadinessSnapshot
import com.yamstack.viim.ui.ViimRoot
import com.yamstack.viim.ui.ViimTheme

class MainActivity : ComponentActivity() {
    private var network: NetworkStatusService? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("viim_recovery", MODE_PRIVATE)
        val editor = preferences.edit()
        CarburantFeatureFlags.clearPersistedDebugOverrides { editor.remove(it) }
        editor.apply()
        enableEdgeToEdge()
        val networkService = NetworkStatusService(AndroidNetworkPathMonitor(getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager))
        network = networkService
        val graph = viim
        setContent {
            ViimTheme {
                var onboarded by remember { mutableStateOf(graph.profiles.isOnboardingComplete) }
                var online by remember { mutableStateOf(networkService.isOnline) }
                var tick by remember { mutableIntStateOf(0) }
                DisposableEffect(Unit) { networkService.onStatusChanged = { online = it }; onDispose { networkService.onStatusChanged = null } }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
                if (!onboarded) {
                    OnboardingScreen { onboarded = true; tick++ }
                } else {
                    val monitoring by LocationTrackingService.running.collectAsState()
                    val readiness = remember(tick) { LocationPermissionState.readiness(this, graph.profiles.locationPermissionAsked) }
                    val contacts = remember(tick) { runCatching { graph.vault.loadContacts() }.getOrNull() }
                    val healthChanges by graph.healthJournal.changes.collectAsState()
                    val health by produceState(com.yamstack.viim.diagnostics.CollectionHealthSnapshot.UNAVAILABLE, readiness, tick, healthChanges) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val stale = runCatching { graph.journal.activeDrafts().any { it.phase == "active" && com.yamstack.viim.trip.TripRecorder.isActiveDraftStale(it.lastUpdatedAtMs, System.currentTimeMillis()) } }.getOrDefault(false)
                            graph.health.snapshot(readiness, stale)
                        }
                    }
                    LaunchedEffect(readiness) {
                        // Miroir de `lastHealthReadinessEvent` : une transition, un événement.
                        val kind = if (readiness == LocationReadiness.READY) com.yamstack.viim.diagnostics.CollectionHealthEventKind.TRACKING_READY else com.yamstack.viim.diagnostics.CollectionHealthEventKind.TRACKING_NOT_READY
                        if (lastHealthReadiness != kind) { lastHealthReadiness = kind; graph.io.execute { graph.health.record(kind) } }
                        if (readiness != LocationReadiness.PERMISSION_DENIED && readiness != LocationReadiness.PERMISSION_NOT_DETERMINED &&
                            LocationTrackingService.hasFineLocation(this@MainActivity)) LocationTrackingService.start(this@MainActivity, "activity")
                    }
                    val snapshot = ProtectionReadinessSnapshot.evaluate(readiness, monitoring, LocationTrackingService.hasBackgroundLocation(this@MainActivity), contacts, online, health)
                    ViimRoot(readiness, snapshot) { tick++ }
                }
            }
        }
    }

    private var lastHealthReadiness: com.yamstack.viim.diagnostics.CollectionHealthEventKind? = null

    override fun onDestroy() { network?.close(); network = null; super.onDestroy() }
}
