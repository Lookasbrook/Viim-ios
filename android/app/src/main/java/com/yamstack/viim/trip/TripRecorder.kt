package com.yamstack.viim.trip

import com.yamstack.viim.core.TripDistanceCalculator
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.data.room.ActiveTripJournal
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.location.TripDetectionRules

/**
 * Portage de `TripRecorder.swift` : persiste les trajets terminés et récupère les
 * brouillons laissés par une interruption (processus tué, redémarrage).
 */
class TripRecorder(
    private val journal: ActiveTripJournal,
    private val tripManager: TripManager,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val processed = mutableSetOf<String>()
    var vehicleType: VehicleType = VehicleType.MOTO

    @Synchronized
    fun persistCompletedTrip(trip: CompletedDetectedTrip) {
        if (!processed.add(trip.id)) return
        val samples = try { journal.samples(trip.id) } catch (e: Exception) {
            // Le brouillon reste durable et sera retenté au prochain lancement : persister
            // avec une liste vide transformerait une panne transitoire en rejet définitif.
            processed.remove(trip.id)
            ViimDiagnostics.log("trip.recorder.samples.failed id=${trip.id} source=live")
            return
        }
        handle(tripManager.persistCompletedTrip(trip, samples, vehicleType), trip.id, samples.size, "live")
    }

    @Synchronized
    fun recoverActiveTrips() {
        val drafts = try { journal.activeDrafts() } catch (e: Exception) {
            ViimDiagnostics.log("trip.recorder.recover.failed"); return
        }
        drafts.forEach { draft ->
            if (!processed.add(draft.id)) return@forEach
            val samples = try { journal.samples(draft.id) } catch (e: Exception) {
                processed.remove(draft.id)
                ViimDiagnostics.log("trip.recorder.samples.failed id=${draft.id} source=recovery")
                return@forEach
            }
            val vehicle = VehicleType.entries.firstOrNull { it.storageValue == draft.vehicleType } ?: vehicleType
            if (draft.phase == "active" && isActiveDraftStale(draft.lastUpdatedAtMs, now())) {
                ViimDiagnostics.log("trip.capture.outcome id=${draft.id} status=rejected reason=staleActiveTrip source=recovery")
                finalize(draft.id, "rejected", "staleActiveTrip", "recovery", samples.size)
                return@forEach
            }
            if (draft.phase == "candidate" && !TripDetectionRules.shouldBegin(samples, vehicle)) {
                if (isCandidateExpired(draft.lastUpdatedAtMs, now())) {
                    ViimDiagnostics.log("trip.capture.outcome id=${draft.id} status=rejected reason=staleCandidate")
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
            val outcome = tripManager.persistCompletedTrip(completed, samples, vehicle)
            handle(outcome, draft.id, samples.size, "recovered")
            if (outcome.shouldDeleteJournal) ViimDiagnostics.log("trip.recorder.recovered id=${draft.id} samples=${samples.size}")
        }
    }

    private fun handle(outcome: TripPersistenceOutcome, id: String, sampleCount: Int, source: String) {
        ViimDiagnostics.log("trip.capture.outcome id=$id status=${outcome.status} reason=${outcome.reason} source=$source")
        if (outcome.shouldDeleteJournal) finalize(id, outcome.status, outcome.reason, source, sampleCount)
        else processed.remove(id)
    }

    private fun finalize(id: String, status: String, reason: String, source: String, count: Int) {
        try { journal.finalizeTrip(id, status, reason, source, count) }
        catch (e: Exception) { ViimDiagnostics.log("trip.recorder.cleanup.failed") }
    }

    companion object {
        const val maximumRecoverableActiveDraftAgeMs = 12L * 60 * 60 * 1000
        fun isActiveDraftStale(lastUpdatedAtMs: Long, nowMs: Long) = nowMs - lastUpdatedAtMs > maximumRecoverableActiveDraftAgeMs
        /** Portage de `LocationService.isCandidateExpired` (fenêtre candidate de 15 min). */
        fun isCandidateExpired(lastUpdatedAtMs: Long, nowMs: Long) = nowMs - lastUpdatedAtMs >= TripDetector.Constants.candidateWindowMs
    }
}
