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
import com.yamstack.viim.fuel.FuelFillUpStore
import com.yamstack.viim.fuel.FuelSettings
import com.yamstack.viim.profile.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val Context.maintenanceDataStore by preferencesDataStore("viim_maintenance")

/** Graphe d'objets de l'app (équivalent des `@StateObject` créés dans `ViimApp.swift`). */
class ViimGraph(private val context: Context) {
    val db = ViimDatabase.open(context)
    val journal = ActiveTripJournal(db)
    val tripStore = TripStore(db)
    val fuelFillUps by lazy { FuelFillUpStore(db.fuelFillUpDao()) }
    val tripManager by lazy { TripManager(tripStore, fuelFillUps) }
    val tripPlaces by lazy { com.yamstack.viim.trip.TripPlaceResolver(context.applicationContext) }
    private val enrichmentScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    val fuelCostEnricher by lazy { com.yamstack.viim.fuel.TripFuelCostEnricher(tripManager, com.yamstack.viim.fuel.AndroidTripEndpointLocalityResolver(context.applicationContext)) }
    val healthJournal by lazy { com.yamstack.viim.diagnostics.CollectionHealthJournal(java.io.File(context.noBackupFilesDir, "ViimCollectionHealth.json")) }
    val health by lazy { com.yamstack.viim.diagnostics.CollectionHealthRecorder(healthJournal) }
    val recorder by lazy { TripRecorder(journal, tripManager, scheduleEnrichment = { requests -> enrichmentScope.launch { fuelCostEnricher.enrichPending(requests) } }, health = health) }
    /** Les écritures Room de la détection restent hors du thread principal, dans l'ordre d'arrivée. */
    val io = Executors.newSingleThreadExecutor { Thread(it, "viim-trips") }
    val detector by lazy { TripDetector(journal, { completed -> recorder.persistCompletedTrip(completed) }) }
    private val safetyDir get() = context.noBackupFilesDir
    val collisionShadowJournal by lazy { com.yamstack.viim.safety.CollisionShadowJournal(java.io.File(safetyDir, "ViimCollisionShadow.json")) }
    val collisionReviewJournal by lazy { com.yamstack.viim.safety.CollisionShadowReviewJournal(java.io.File(safetyDir, "ViimCollisionShadowReviews.json")) }
    val collisionCoverageJournal by lazy { com.yamstack.viim.safety.CollisionShadowCoverageJournal(java.io.File(safetyDir, "ViimCollisionShadowCoverage.json")) }
    val vNextModelBundle by lazy { com.yamstack.viim.sensors.ViimVNextModelBundle.loadFromAssets(context.assets) }
    val vehicleModeDetector by lazy { com.yamstack.viim.sensors.VehicleModeConsistencyDetector(vNextModelBundle) }
    /** Observation seule : aucune alerte, aucun réseau (miroir de `CollisionShadowMonitor`). */
    val collisionShadowMonitor by lazy {
        com.yamstack.viim.safety.CollisionShadowMonitor(
            context.applicationContext,
            collisionShadowJournal,
            collisionCoverageJournal,
            vNextModelBundle,
            vehicleModeDetector
        )
    }
    /** Boîte de réception collision durable, sans source, notification ni transport (comme le build iOS). */
    val collisionEventCoordinator by lazy { com.yamstack.viim.safety.CollisionEventCoordinator(com.yamstack.viim.safety.CollisionEventJournal(java.io.File(safetyDir, "ViimCollisionEventInbox.json"))) }
    /** Reconnaissance d'activité passive (preuve de conduite pour la santé de collecte). */
    val motion by lazy { com.yamstack.viim.location.MotionActivityService(context.applicationContext) }
    val profiles = ProfileStore(context.getSharedPreferences("viim_profile", Context.MODE_PRIVATE))
    val roadSafetyPack by lazy { com.yamstack.viim.sensors.RoadSafetyPack.loadFromAssets(context.assets) }
    private val ttsSpeaker by lazy { com.yamstack.viim.sensors.RoadCompanionEngine.createAndroidSpeaker(context) }
    val roadCompanionEngine by lazy {
        com.yamstack.viim.sensors.RoadCompanionEngine(
            pack = roadSafetyPack,
            prefs = context.getSharedPreferences("viim_road_companion", Context.MODE_PRIVATE),
            voiceSpeaker = ttsSpeaker
        )
    }
    val weatherClient by lazy { com.yamstack.viim.network.WeatherClient() }
    val roadConditionsPack by lazy { com.yamstack.viim.sensors.RoadConditionsPack.loadFromAssets(context.assets) }
    val roadConditionsEngine by lazy {
        com.yamstack.viim.sensors.RoadConditionsEngine(
            pack = roadConditionsPack,
            weatherClient = weatherClient,
            context = context.applicationContext,
            isVoiceEnabled = { roadCompanionEngine.isVoiceGuidanceEnabled.value },
            voiceSpeaker = ttsSpeaker
        )
    }
    val autoFuelPriceService by lazy {
        com.yamstack.viim.fuel.AutoFuelPriceService(
            profiles = profiles,
            localityResolver = com.yamstack.viim.fuel.AndroidTripEndpointLocalityResolver(context.applicationContext),
            onConfigured = { p, f -> io.execute { recorder.configure(p, f) } }
        )
    }
    val sponsoredRepository by lazy {
        com.yamstack.viim.sponsored.SponsoredContentRepository(
            prefs = context.getSharedPreferences("viim_sponsored", Context.MODE_PRIVATE)
        )
    }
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
        // Idempotent (même PendingIntent) ; sans permission, l'échec est seulement journalisé.
        graph.motion.start { ViimDiagnostics.log("motion.updates.unavailable") }
        graph.io.execute {
            configure(graph.profiles.profile.value, graph.profiles.fuelSettings.value)
            graph.recorder.recoverActiveTrips()
            graph.collisionEventCoordinator.restore()
        }
        // Miroir de `TripRecorder.configure(profile:fuelSettings:)` appelé à chaque changement de profil ou de prix.
        appScope.launch {
            combine(graph.profiles.profile, graph.profiles.fuelSettings) { p, f -> p to f }.drop(1).collect { (p, f) ->
                graph.io.execute { configure(p, f) }
            }
        }
        // Compagnon de route hors-ligne, météo & tarification automatique selon la région GPS.
        appScope.launch {
            graph.sponsoredRepository.refreshIfNeeded()
        }
        appScope.launch {
            combine(
                com.yamstack.viim.location.LocationTrackingService.latestLocation,
                graph.profiles.profile
            ) { loc, profile -> loc to profile }.collect { (loc, profile) ->
                val vehicle = profile?.vehicle ?: com.yamstack.viim.core.VehicleType.MOTO
                graph.roadCompanionEngine.evaluate(loc, vehicle)
                graph.roadConditionsEngine.refreshIfNeeded(loc, vehicle)
                graph.autoFuelPriceService.syncForLocation(loc, profile)
            }
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun configure(profile: UserProfile?, fuel: FuelSettings) {
        profile ?: return
        graph.recorder.configure(profile, fuel)
        graph.detector.configure(profile.vehicle)
        // Le type de véhicule doit être connu avant toute activation capteur, même en lancement de fond.
        graph.collisionShadowMonitor.configure(profile.vehicle)
        graph.vehicleModeDetector.setDeclaredVehicle(profile.vehicle)
    }
}

typealias ViimAppGraph = ViimGraph

val Context.viim: ViimGraph get() = (applicationContext as ViimApplication).graph
