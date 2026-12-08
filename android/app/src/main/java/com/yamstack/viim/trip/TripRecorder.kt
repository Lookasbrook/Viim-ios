package com.yamstack.viim.trip

import com.yamstack.viim.core.TripDistanceCalculator
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.data.room.ActiveTripJournal
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.fuel.FuelPriceSource
import com.yamstack.viim.diagnostics.CollectionHealthPersistenceFailure
import com.yamstack.viim.diagnostics.CollectionHealthRecorder
import com.yamstack.viim.diagnostics.CollectionHealthTripOutcome
import com.yamstack.viim.fuel.FuelSettings
import com.yamstack.viim.fuel.TripFuelCostEnrichmentRequest
import com.yamstack.viim.fuel.VehicleFuelProfile
import com.yamstack.viim.profile.UserProfile
import com.yamstack.viim.location.TripDetectionRules

/**
 * Portage de `TripRecorder.swift` : persiste les trajets terminés et récupère les
 * brouillons laissés par une interruption (processus tué, redémarrage).
 */
class TripRecorder(
    private val journal: ActiveTripJournal,
    private val tripManager: TripManager,
    /** Planifie l'enrichissement officiel hors du fil d'enregistrement (null : désactivé, ex. tests). */
    private val scheduleEnrichment: ((List<TripFuelCostEnrichmentRequest>) -> Unit)? = null,
    /** Journal de santé de la collecte (null : désactivé). */
    private val health: CollectionHealthRecorder? = null,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val processed = mutableSetOf<String>()
    var vehicleType: VehicleType = VehicleType.MOTO
    private var userProfile: UserProfile? = null
    private var fuelSettings: FuelSettings? = null

    /** Miroir de `TripRecorder.configure(profile:fuelSettings:)`. */
    @Synchronized
    fun configure(profile: UserProfile, fuelSettings: FuelSettings?) {
        userProfile = profile; this.fuelSettings = fuelSettings; vehicleType = profile.vehicle
        schedulePendingOfficialFuelCostEnrichment()
    }

    /** Miroir de `schedulePendingOfficialFuelCostEnrichment`. */
    private fun schedulePendingOfficialFuelCostEnrichment() {
        val schedule = scheduleEnrichment ?: return
        val settings = fuelSettings?.takeIf { it.priceSource == FuelPriceSource.OFFICIAL_PUBLIC_DATA } ?: return
        val active = resolvedFuelProfile(vehicleType) ?: return
        val requests = tripManager.state.value.recentTrips.filter { t ->
            t.vehicleType == vehicleType && t.fuel?.fuelCostMinorUnits == null && t.fuelLiters != null &&
                t.fuelProfileName == active.canonicalName && t.fuel?.fuelProfileFuelType == settings.fuelType &&
                t.fuel?.fuelProfileSource == active.sourceIdentifier && settings.canSnapshotCost(t.endMs)
        }.map { TripFuelCostEnrichmentRequest(it.id, it.routePoints, settings, it.endMs) }
        if (requests.isNotEmpty()) schedule(requests)
    }

    private fun resolvedFuelProfile(tripVehicle: VehicleType): VehicleFuelProfile? {
        val profile = userProfile ?: return null
        return tripManager.calibratedFuelProfile(profile)?.takeIf { it.vehicleType == tripVehicle }
    }

    @Synchronized
    fun persistCompletedTrip(trip: CompletedDetectedTrip) {
        if (!processed.add(trip.id)) return
        val samples = try { journal.samples(trip.id) } catch (e: Exception) {
            // Le brouillon reste durable et sera retenté au prochain lancement : persister
            // avec une liste vide transformerait une panne transitoire en rejet définitif.
            processed.remove(trip.id)
            ViimDiagnostics.log("trip.recorder.samples.failed id=${trip.id} source=live")
            health?.failure(CollectionHealthPersistenceFailure.ACTIVE_TRIP_JOURNAL_READ)
            return
        }
        handle(tripManager.persistCompletedTrip(trip, samples, vehicleType, fuelProfile = resolvedFuelProfile(vehicleType), fuelSettings = fuelSettings), trip.id, samples.size, "live", trip.endedAtMs)
    }

    @Synchronized
    fun recoverActiveTrips() {
        val drafts = try { journal.activeDrafts() } catch (e: Exception) {
            ViimDiagnostics.log("trip.recorder.recover.failed"); health?.failure(CollectionHealthPersistenceFailure.ACTIVE_TRIP_JOURNAL_READ); return
        }
        drafts.forEach { draft ->
            if (!processed.add(draft.id)) return@forEach
            val samples = try { journal.samples(draft.id) } catch (e: Exception) {
                processed.remove(draft.id)
                ViimDiagnostics.log("trip.recorder.samples.failed id=${draft.id} source=recovery")
                health?.failure(CollectionHealthPersistenceFailure.ACTIVE_TRIP_JOURNAL_READ)
                return@forEach
            }
            val vehicle = VehicleType.entries.firstOrNull { it.storageValue == draft.vehicleType } ?: vehicleType
            if (draft.phase == "active" && isActiveDraftStale(draft.lastUpdatedAtMs, now())) {
                ViimDiagnostics.log("trip.capture.outcome id=${draft.id} status=rejected reason=staleActiveTrip source=recovery")
                health?.outcome(CollectionHealthTripOutcome.REJECTED, draft.lastUpdatedAtMs)
                finalize(draft.id, "rejected", "staleActiveTrip", "recovery", samples.size)
                return@forEach
            }
            if (draft.phase == "candidate" && !TripDetectionRules.shouldBegin(samples, vehicle)) {
                if (isCandidateExpired(draft.lastUpdatedAtMs, now())) {
                    ViimDiagnostics.log("trip.capture.outcome id=${draft.id} status=rejected reason=staleCandidate")
                    health?.outcome(CollectionHealthTripOutcome.REJECTED, draft.lastUpdatedAtMs)
                    finalize(draft.id, "rejected", "staleCandidate", "recovery", samples.size)
                } else {
                    // Candidat encore vivant (créé pendant le lancement) : le supprimer perdrait la preuve.
                    processed.remove(draft.id)
                    ViimDiagnostics.log("trip.recorder.candidate.deferred id=${draft.id} samples=${samples.size}")
                }
                return@forEach
            }
            val distance = TripDistanceCalculator.analyze(samples, vehicle).distanceMeters.takeIf { it >= 80 } ?: draft.distanceMeters
            val completed = CompletedDetectedTrip(draft.id, draft.startedAtMs, draft.lastMovingAtMs, distance, samples.size,
                TripDetector.observedMovementDurationMs(samples))
            val outcome = tripManager.persistCompletedTrip(completed, samples, vehicle, fuelProfile = resolvedFuelProfile(vehicle), fuelSettings = fuelSettings)
            handle(outcome, draft.id, samples.size, "recovered", draft.lastMovingAtMs)
            if (outcome.shouldDeleteJournal) ViimDiagnostics.log("trip.recorder.recovered id=${draft.id} samples=${samples.size}")
        }
    }

    private fun handle(outcome: TripPersistenceOutcome, id: String, sampleCount: Int, source: String, evidenceAtMs: Long) {
        ViimDiagnostics.log("trip.capture.outcome id=$id status=${outcome.status} reason=${outcome.reason} source=$source")
        health?.outcome(when (outcome) {
            TripPersistenceOutcome.Persisted, TripPersistenceOutcome.Duplicate -> if (source == "recovered") CollectionHealthTripOutcome.RECOVERED else CollectionHealthTripOutcome.PERSISTED
            is TripPersistenceOutcome.Rejected -> CollectionHealthTripOutcome.REJECTED
            is TripPersistenceOutcome.FailedRetryable -> CollectionHealthTripOutcome.FAILED_RETRYABLE
        }, evidenceAtMs = evidenceAtMs)
        if (outcome === TripPersistenceOutcome.Persisted || outcome === TripPersistenceOutcome.Duplicate) schedulePendingOfficialFuelCostEnrichment()
        if (outcome.shouldDeleteJournal) finalize(id, outcome.status, outcome.reason, source, sampleCount)
        else processed.remove(id)
    }

    private fun finalize(id: String, status: String, reason: String, source: String, count: Int) {
        try { journal.finalizeTrip(id, status, reason, source, count) }
        catch (e: Exception) { ViimDiagnostics.log("trip.recorder.cleanup.failed"); health?.failure(CollectionHealthPersistenceFailure.ACTIVE_TRIP_JOURNAL_WRITE) }
    }

    companion object {
        const val maximumRecoverableActiveDraftAgeMs = 12L * 60 * 60 * 1000
        fun isActiveDraftStale(lastUpdatedAtMs: Long, nowMs: Long) = nowMs - lastUpdatedAtMs > maximumRecoverableActiveDraftAgeMs
        /** Portage de `LocationService.isCandidateExpired` (fenêtre candidate de 15 min). */
        fun isCandidateExpired(lastUpdatedAtMs: Long, nowMs: Long) = nowMs - lastUpdatedAtMs >= TripDetector.Constants.candidateWindowMs
    }
}
