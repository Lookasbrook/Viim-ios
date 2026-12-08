package com.yamstack.viim.app

import android.app.Application
import android.content.Context
import com.yamstack.viim.BuildConfig
import com.yamstack.viim.data.room.ActiveTripJournal
import com.yamstack.viim.data.room.ViimDatabase
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.maintenance.MaintenanceStore
import com.yamstack.viim.network.BackendAPIClient
import com.yamstack.viim.profile.ProfileStore
import com.yamstack.viim.security.SecureVault
import com.yamstack.viim.trip.*
import androidx.datastore.preferences.preferencesDataStore
import java.util.concurrent.Executors

private val Context.maintenanceDataStore by preferencesDataStore("viim_maintenance")

/** Graphe d'objets de l'app (équivalent des `@StateObject` créés dans `ViimApp.swift`). */
class ViimGraph(context: Context) {
    val db = ViimDatabase.open(context)
    val journal = ActiveTripJournal(db)
    val tripStore = TripStore(db)
    val tripManager by lazy { TripManager(tripStore) }
    val recorder by lazy { TripRecorder(journal, tripManager) }
    /** Les écritures Room de la détection restent hors du thread principal, dans l'ordre d'arrivée. */
    val io = Executors.newSingleThreadExecutor { Thread(it, "viim-trips") }
    val detector by lazy { TripDetector(journal, { completed -> recorder.persistCompletedTrip(completed) }) }
    val profiles = ProfileStore(context.getSharedPreferences("viim_profile", Context.MODE_PRIVATE))
    val vault by lazy { SecureVault.create(context) }
    val backend by lazy { BackendAPIClient() }
    val maintenance by lazy { MaintenanceStore(context.applicationContext.maintenanceDataStore) }
}

class ViimApplication : Application() {
    lateinit var graph: ViimGraph
        private set

    override fun onCreate() {
        super.onCreate()
        ViimDiagnostics.install(filesDir)
        ViimDiagnostics.logBuildIdentity(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.GIT_SHA)
        graph = ViimGraph(this)
        graph.io.execute {
            graph.profiles.profile.value?.let { graph.recorder.vehicleType = it.vehicle; graph.detector.configure(it.vehicle) }
            graph.recorder.recoverActiveTrips()
        }
    }
}

val Context.viim: ViimGraph get() = (applicationContext as ViimApplication).graph
