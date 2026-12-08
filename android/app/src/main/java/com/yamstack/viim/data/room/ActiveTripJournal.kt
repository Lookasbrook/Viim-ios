package com.yamstack.viim.data.room

import com.yamstack.viim.core.LocationSample
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.trip.TripDetectionJournal
import java.util.UUID

/** Room transactions mirror the candidate, active and terminal journal operations. */
class ActiveTripJournal(private val db: ViimDatabase, private val now: () -> Long = System::currentTimeMillis) : TripDetectionJournal {
    private val dao get() = db.activeTripDraftDao()
    fun activeDrafts() = dao.drafts()
    fun captureOutcomes() = dao.allOutcomes()
    fun samples(tripId: String): List<LocationSample> = dao.samples(tripId).map {
        LocationSample(it.timestampMs, it.latitude, it.longitude, it.speedKmh, it.horizontalAccuracyMeters.toFloat(),
            it.speedAccuracyMetersPerSecond?.toFloat(), it.receivedAtMs, it.altitudeMeters, it.verticalAccuracyMeters)
    }
    override fun saveCandidate(id: String, vehicle: VehicleType, samples: List<LocationSample>, distanceMeters: Double) {
        val first = samples.firstOrNull() ?: return
        val last = samples.last()
        db.runInTransaction {
            val created = dao.draft(id)?.createdAtMs ?: now()
            dao.saveDraft(ActiveTripDraftEntity(id, first.timestampMs, last.timestampMs, last.timestampMs,
                distanceMeters, samples.size, vehicle.storageValue, created, "candidate"))
            replaceSamples(id, samples)
        }
    }
    override fun startTrip(draft: ActiveTripDraftEntity, samples: List<LocationSample>) {
        db.runInTransaction {
            val created = dao.draft(draft.id)?.createdAtMs ?: now()
            dao.saveDraft(draft.copy(createdAtMs = created, phase = "active"))
            replaceSamples(draft.id, samples)
        }
    }
    override fun appendSample(draft: ActiveTripDraftEntity, sample: LocationSample) {
        db.runInTransaction {
            val created = dao.draft(draft.id)?.createdAtMs ?: now()
            dao.saveDraft(draft.copy(createdAtMs = created, phase = "active"))
            insertSample(draft.id, sample)
        }
    }
    fun updateDraft(draft: ActiveTripDraftEntity) {
        db.runInTransaction {
            val created = dao.draft(draft.id)?.createdAtMs ?: now()
            dao.saveDraft(draft.copy(createdAtMs = created, phase = "active"))
        }
    }
    override fun deleteTrip(id: String) { db.runInTransaction { dao.deleteSamples(id); dao.deleteDraft(id) } }
    override fun finalizeTrip(tripId: String, status: String, reason: String, source: String, sampleCount: Int) {
        db.runInTransaction {
            val id = dao.outcomes(tripId).firstOrNull()?.id ?: UUID.randomUUID().toString()
            dao.addOutcome(TripCaptureOutcomeEntity(id, tripId, now(), status, reason, source, sampleCount))
            if (status != "rejected") dao.deleteSamples(tripId)
            dao.deleteDraft(tripId)
        }
    }
    private fun replaceSamples(id: String, samples: List<LocationSample>) {
        dao.deleteSamples(id)
        samples.forEach { insertSample(id, it) }
    }
    private fun insertSample(id: String, sample: LocationSample) {
        dao.addSample(ActiveTripSampleEntity(UUID.randomUUID().toString(), id, sample.timestampMs, sample.receivedAtMs,
            sample.latitude, sample.longitude, sample.speedKmh, sample.horizontalAccuracyMeters.toDouble(),
            sample.speedAccuracyMetersPerSecond?.toDouble(), sample.altitudeMeters, sample.verticalAccuracyMeters, sample.receivedAtMs))
    }
}
