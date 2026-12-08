package com.yamstack.viim.safety

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.ui.assistance.CollisionCalibrationReviewStore
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

/** Portage de CollisionDetectionEngineTests.swift (cas moteur, journaux, couverture, calibration). */
class CollisionDetectionEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun frame(atMs: Long, g: Double, rotation: Double = 0.0, speed: Double?, accuracy: Double = 3.0, speedAtMs: Long?) =
        CollisionSensorFrame(atMs, g, rotation, speed, if (speed == null) null else accuracy, speedAtMs)
    private fun candidate(impactMs: Long) = CollisionShadowCandidate(UUID.randomUUID().toString(), CollisionDetectionEngine.ALGORITHM_VERSION,
        impactMs, impactMs + 1_000, 4.0, 1.0, 50.0, 5.0, 45.0)
    private fun record(tripID: String, tripStart: Long, vehicle: VehicleType, start: Long, end: Long, candidates: Int, gpsRatio: Double = 1.0): CollisionShadowCoverageRecord {
        val frames = max(candidates, ((end - start) / 1000.0 / CollisionShadowCoverageAccumulator.EXPECTED_FRAME_INTERVAL).toInt())
        return CollisionShadowCoverageRecord(UUID.randomUUID().toString(), tripID, tripStart, vehicle, CollisionDetectionEngine.ALGORITHM_VERSION, start, end, end,
            CollisionShadowSessionEndReason.TRIP_ENDED, frames, (frames * gpsRatio).toInt(), candidateCount = candidates)
    }
    private fun max(a: Int, b: Int) = if (a > b) a else b
    private fun file() = File(tmp.newFolder(), "journal.json")

    @Test fun automaticCollisionActivationIsFailClosed() {
        assertFalse(CollisionActivationPrerequisites.SAFE_DEFAULT.canActivate)
        assertEquals(CollisionActivationBlocker.entries.toSet(), CollisionActivationPrerequisites.SAFE_DEFAULT.blockers.toSet())
        val otherwise = CollisionActivationPrerequisites(false, true, true, true, true)
        assertEquals(listOf(CollisionActivationBlocker.SERVER_KILL_SWITCH_DISABLED), otherwise.blockers)
        assertTrue(CollisionActivationPrerequisites(true, true, true, true, true).canActivate)
    }

    @Test fun envelopeHasStableIdempotencyKeyAndOptionalLocation() {
        val e = CollisionEscalationEnvelope("AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE", 1_000, 61_000, consentVersion = "emergency-consent-v1")
        assertTrue(e.isStructurallyValid)
        assertEquals("viim-collision-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee", e.idempotencyKey)
        assertEquals(e, Json.decodeFromString(CollisionEscalationEnvelope.serializer(), Json.encodeToString(CollisionEscalationEnvelope.serializer(), e)))
        assertFalse(e.copy(latitude = 45.0).isStructurallyValid)
    }

    @Test fun escalationCannotDeliverBeforeDeadlineAndCancelledNeverReleases() {
        val r = CollisionEscalationRecord(CollisionEscalationEnvelope("id", 0, 60_000, 45.0, -73.0, "v1"))
        val e = assertThrows(CollisionEscalationTransitionError::class.java) { r.releaseForDelivery(59_000) }
        assertEquals(CollisionEscalationTransitionError.Reason.CONFIRMATION_WINDOW_OPEN, e.reason)
        r.releaseForDelivery(60_000); r.markProviderAccepted("msg", 61_000); r.markDelivered(62_000)
        assertEquals(CollisionEscalationPhase.DELIVERED, r.phase)

        val c = CollisionEscalationRecord(CollisionEscalationEnvelope("id2", 0, 60_000, consentVersion = "v1"))
        c.cancel(10_000)
        assertThrows(CollisionEscalationTransitionError::class.java) { c.releaseForDelivery(70_000) }
        assertEquals(CollisionEscalationPhase.CANCELLED, c.phase)
    }

    @Test fun shadowMonitorRunsOnlyForActiveMotorizedTripsWithHardware() {
        assertTrue(CollisionShadowMonitor.shouldMonitor(true, VehicleType.VOITURE, true, true))
        assertTrue(CollisionShadowMonitor.shouldMonitor(true, VehicleType.MOTO, true, true))
        assertFalse(CollisionShadowMonitor.shouldMonitor(true, VehicleType.VELO, true, true))
        assertFalse(CollisionShadowMonitor.shouldMonitor(false, VehicleType.VOITURE, true, true))
        assertFalse(CollisionShadowMonitor.shouldMonitor(true, VehicleType.VOITURE, true, false))
        assertFalse(CollisionShadowMonitor.shouldMonitor(true, VehicleType.VOITURE, false, true))
        assertFalse(CollisionShadowMonitor.shouldMonitor(true, null, true, true))
        assertFalse(CollisionShadowMonitor.shouldResetMonitoringContext("a", "a", VehicleType.VOITURE, VehicleType.VOITURE))
        assertTrue(CollisionShadowMonitor.shouldResetMonitoringContext("a", "b", VehicleType.VOITURE, VehicleType.VOITURE))
        assertTrue(CollisionShadowMonitor.shouldResetMonitoringContext("a", "a", VehicleType.VOITURE, VehicleType.MOTO))
    }

    @Test fun impactAtRestDoesNotArm() {
        val e = CollisionDetectionEngine()
        assertNull(e.ingest(frame(1_000_000, 5.0, speed = 0.0, speedAtMs = 1_000_000)))
        assertFalse(e.hasPendingImpact)
    }

    @Test fun movingImpactWithoutReliableSpeedLossExpires() {
        val e = CollisionDetectionEngine(); val t = 2_000_000L
        assertNull(e.ingest(frame(t, 4.5, speed = 52.0, speedAtMs = t)))
        assertTrue(e.hasPendingImpact)
        assertNull(e.ingest(frame(t + 6_000, 0.1, speed = 48.0, speedAtMs = t + 6_000)))
        assertFalse(e.hasPendingImpact)
    }

    @Test fun impactAndReliableSpeedLossCreatesShadowCandidate() {
        val e = CollisionDetectionEngine(); val t = 3_000_000L
        assertNull(e.ingest(frame(t, 4.2, 2.4, 54.0, 3.0, t)))
        val c = e.ingest(frame(t + 2_000, 0.3, 0.2, 8.0, 4.0, t + 2_000))!!
        assertEquals(CollisionDetectionEngine.ALGORITHM_VERSION, c.algorithmVersion)
        assertEquals(t, c.impactAtMs); assertEquals(t + 2_000, c.confirmedAtMs)
        assertEquals(4.2, c.peakUserAccelerationG, 1e-6); assertEquals(2.4, c.peakRotationRate, 1e-6)
        assertEquals(54.0, c.preImpactSpeedKmh, 1e-6); assertEquals(8.0, c.postImpactSpeedKmh, 1e-6); assertEquals(46.0, c.speedLossKmh, 1e-6)
        assertEquals(3.0, c.preImpactSpeedAccuracyKmh); assertEquals(4.0, c.postImpactSpeedAccuracyKmh)
        assertTrue(c.isStructurallyValid); assertFalse(e.hasPendingImpact)
    }

    @Test fun apparentSpeedLossInsideCombinedUncertaintyIsRejected() {
        val e = CollisionDetectionEngine(); val t = 3_500_000L
        assertNull(e.ingest(frame(t, 4.2, speed = 60.0, accuracy = 9.0, speedAtMs = t)))
        assertNull(e.ingest(frame(t + 2_000, 0.2, speed = 48.0, accuracy = 9.0, speedAtMs = t + 2_000)))
        assertTrue(e.hasPendingImpact)
    }

    @Test fun staleOrInaccurateGPSSpeedCannotArm() {
        val t = 4_000_000L
        val stale = CollisionDetectionEngine()
        assertNull(stale.ingest(frame(t, 5.0, speed = 60.0, accuracy = 2.0, speedAtMs = t - 4_000))); assertFalse(stale.hasPendingImpact)
        val inaccurate = CollisionDetectionEngine()
        assertNull(inaccurate.ingest(frame(t, 5.0, speed = 60.0, accuracy = 12.0, speedAtMs = t))); assertFalse(inaccurate.hasPendingImpact)
    }

    @Test fun cooldownSuppressesDuplicateCandidates() {
        val e = CollisionDetectionEngine(); val t = 5_000_000L
        e.ingest(frame(t, 4.0, speed = 50.0, speedAtMs = t))
        assertNotNull(e.ingest(frame(t + 1_000, 0.2, speed = 5.0, speedAtMs = t + 1_000)))
        assertNull(e.ingest(frame(t + 10_000, 5.0, speed = 55.0, speedAtMs = t + 10_000)))
        assertFalse(e.hasPendingImpact)
    }

    @Test fun policyQualifiesOnlyFreshAccurateSpeed() {
        val p = CollisionDetectionPolicy.SHADOW_V2
        assertNotNull(p.qualifiedSpeed(frame(10_000, 0.0, speed = 40.0, speedAtMs = 9_000)))
        assertNull(p.qualifiedSpeed(frame(10_000, 0.0, speed = 40.0, speedAtMs = 6_000)))
        assertNull(p.qualifiedSpeed(frame(10_000, 0.0, speed = 40.0, accuracy = 9.5, speedAtMs = 10_000)))
        assertNull(p.qualifiedSpeed(frame(10_000, 0.0, speed = null, speedAtMs = null)))
    }

    @Test fun shadowJournalIsBoundedIdempotentAndWithoutCoordinates() {
        val f = file(); val j = CollisionShadowJournal(f, retentionLimit = 2)
        val list = (1..3).map { candidate(it * 100_000L).contextualized("trip", VehicleType.VOITURE) }
        list.forEach(j::append)
        j.append(list.last())
        assertEquals(list.takeLast(2), j.load())
        val text = f.readText()
        assertFalse(text.contains("latitude")); assertFalse(text.contains("longitude"))
        assertThrows(BoundedJsonFile.Integrity::class.java) { j.append(list.last().copy(peakRotationRate = 9.0)) }
        assertThrows(BoundedJsonFile.Integrity::class.java) { j.append(candidate(1).copy(speedLossKmh = 1.0)) }
        assertEquals(list.takeLast(2), j.load())
    }

    @Test fun shadowJournalQuarantinesMalformedEvidenceAndKeepsRecording() {
        val f = file().apply { writeText("{broken") }
        val j = CollisionShadowJournal(f)
        assertThrows(BoundedJsonFile.Integrity::class.java) { j.load() }
        val c = candidate(1_000); j.append(c)
        assertEquals(listOf(c), j.load())
        assertEquals(1, f.parentFile!!.listFiles()!!.count { it.name.contains(".corrupt-") })
    }

    @Test fun reviewJournalDoesNotRewriteEvidenceAndKeepsOriginalDate() {
        val cf = file(); val rf = File(cf.parentFile, "reviews.json"); val covf = File(cf.parentFile, "cov.json")
        val c = candidate(1_000); CollisionShadowJournal(cf).append(c)
        val before = cf.readBytes()
        val reviews = CollisionShadowReviewJournal(rf)
        val store = CollisionCalibrationReviewStore(CollisionShadowJournal(cf), reviews, CollisionShadowCoverageJournal(covf))
        store.review(c.id, CollisionShadowReviewLabel.ROAD_IMPACT)
        val first = reviews.load().single()
        reviews.setReview(c.id, CollisionShadowReviewLabel.ROAD_IMPACT, first.reviewedAtMs + 5_000)
        assertEquals(first, reviews.load().single())
        assertArrayEquals(before, cf.readBytes())
        assertThrows(IllegalStateException::class.java) { store.review("missing", CollisionShadowReviewLabel.UNCERTAIN) }
    }

    @Test fun pendingReviewExcludesReviewedAndSortsNewestFirst() {
        val a = candidate(1_000); val b = candidate(2_000); val c = candidate(3_000)
        val pending = com.yamstack.viim.ui.assistance.CollisionCalibrationReviewStore.pending(listOf(a, b, c),
            listOf(CollisionShadowReviewAnnotation(b.id, CollisionShadowReviewLabel.HARD_BRAKING, 5_000)))
        assertEquals(listOf(c, a), pending)
    }

    @Test fun coverageAccumulatorMeasuresFramesGapsAndRejectsRegression() {
        val acc = CollisionShadowCoverageAccumulator(CollisionShadowTripContext("t", 0), VehicleType.VOITURE, 0)
        assertFalse(acc.ingest(frame(20, 0.0, speed = 30.0, speedAtMs = 20), true))
        assertTrue(acc.ingest(frame(1_520, 0.0, speed = null, speedAtMs = null), false))
        assertFalse(acc.ingest(frame(1_000, 0.0, speed = null, speedAtMs = null), false))
        acc.noteCandidate(1_600); acc.noteMotionError(1_700); acc.finish(2_000, CollisionShadowSessionEndReason.TRIP_ENDED)
        val r = acc.record
        assertEquals(2, r.frameCount); assertEquals(1, r.qualifiedGPSFrameCount); assertEquals(1, r.gapCount)
        assertEquals(1.5, r.maximumMotionGap, 1e-9); assertEquals(1.48, r.missingMotionDuration, 1e-9)
        assertEquals(1, r.candidateCount); assertEquals(1, r.motionErrorCount); assertEquals(2_000L, r.endedAtMs)
        assertTrue(r.isStructurallyValid)
    }

    @Test fun coverageJournalIsMonotonicAndNeverReopensFinalSession() {
        val f = file(); val j = CollisionShadowCoverageJournal(f)
        val acc = CollisionShadowCoverageAccumulator(CollisionShadowTripContext("t", 0), VehicleType.MOTO, 0)
        acc.ingest(frame(20, 0.0, speed = null, speedAtMs = null), false); acc.checkpoint(30_000)
        val open = acc.record; j.upsert(open)
        acc.finish(40_000, CollisionShadowSessionEndReason.TRIP_ENDED); val final = acc.record; j.upsert(final)
        assertEquals(listOf(final), j.load())
        assertThrows(BoundedJsonFile.Integrity::class.java) { j.upsert(open) }
        assertThrows(BoundedJsonFile.Integrity::class.java) { j.upsert(final.copy(frameCount = 5, lastCheckpointAtMs = 40_000)) }
        assertFalse(f.readText().contains("latitude"))
    }

    @Test fun coverageSummaryKeepsCollectionAndDetectionCountersSeparate() {
        val s0 = 900_000L
        val completed = CollisionShadowCoverageAccumulator(CollisionShadowTripContext("a", s0), VehicleType.VOITURE, s0)
        completed.ingest(frame(s0 + 1_000, 0.0, speed = 30.0, speedAtMs = s0 + 1_000), true)
        completed.noteCandidate(s0 + 1_000); completed.finish(s0 + 2_000, CollisionShadowSessionEndReason.TRIP_ENDED)
        val unfinished = CollisionShadowCoverageAccumulator(CollisionShadowTripContext("b", s0), VehicleType.MOTO, s0)
        unfinished.ingest(frame(s0 + 1_000, 0.0, speed = null, speedAtMs = null), false); unfinished.noteMotionError(s0 + 2_000)
        val s = CollisionShadowCoverageSummary.summarize(listOf(completed.record, unfinished.record))
        assertEquals(2, s.sessionCount); assertEquals(1, s.completedSessionCount); assertEquals(1, s.unfinishedSessionCount)
        assertEquals(2, s.frameCount); assertEquals(1, s.qualifiedGPSFrameCount); assertEquals(0.5, s.qualifiedGPSRatio)
        assertEquals(1, s.candidateCount); assertEquals(1, s.motionErrorCount)
    }

    @Test fun coverageSummaryJoinsFinalizedTripsWithoutDoubleCounting() {
        val o = 10_000_000L; val trip = "trip"
        val records = listOf(record(trip, o, VehicleType.VOITURE, o, o + 60_000, 1), record(trip, o, VehicleType.VOITURE, o + 30_000, o + 90_000, 2),
            record("other", o, VehicleType.MOTO, o, o + 50_000, 1))
        val trips = listOf(CollisionShadowFinalizedTripEvidence(trip, o, o + 100_000, 100.0, 10.0, VehicleType.VOITURE),
            CollisionShadowFinalizedTripEvidence("t2", o + 200_000, o + 300_000, 100.0, 20.0, VehicleType.VOITURE))
        val real = candidate(o + 40_000).contextualized(trip, VehicleType.VOITURE)
        val road = candidate(o + 70_000).contextualized(trip, VehicleType.VOITURE)
        val ann = listOf(CollisionShadowReviewAnnotation(real.id, CollisionShadowReviewLabel.REAL_COLLISION, o + 400_000),
            CollisionShadowReviewAnnotation(road.id, CollisionShadowReviewLabel.ROAD_IMPACT, o + 400_000))
        val s = CollisionShadowCoverageSummary.summarize(records, trips, listOf(real, road), ann, observationEndedAtMs = o + 500_000)
        assertEquals(2, s.eligibleTripCount); assertEquals(1, s.coveredTripCount); assertEquals(1, s.unmatchedSessionCount)
        assertEquals(200.0, s.eligibleDrivingDuration, 1e-9); assertEquals(90.0, s.monitoredDrivingDuration, 1e-9)
        assertEquals(0.45, s.monitoringCoverageRatio!!, 1e-9); assertEquals(9.0, s.estimatedMonitoredDistanceKm, 1e-3)
        assertEquals(2, s.matchedCandidateCount); assertEquals(2_000.0 / 9, s.candidatesPerThousandMonitoredKm!!, 1e-3)
        assertEquals(2, s.reviewedCandidateCount); assertEquals(1, s.realCollisionReviewCount); assertEquals(0.5, s.realCollisionRatioAmongReviewed)
    }

    @Test fun coverageSummaryRejectsVehicleMismatchAndFailedEvidence() {
        val o = 20_000_000L
        val trip = CollisionShadowFinalizedTripEvidence("t", o, o + 60_000, 60.0, 1.0, VehicleType.VOITURE)
        val c = candidate(o + 30_000).contextualized("t", VehicleType.MOTO)
        val s = CollisionShadowCoverageSummary.summarize(listOf(record("t", o, VehicleType.MOTO, o, o + 60_000, 1)), listOf(trip), listOf(c),
            listOf(CollisionShadowReviewAnnotation(c.id, CollisionShadowReviewLabel.REAL_COLLISION, o + 70_000)), observationEndedAtMs = o + 100_000)
        assertEquals(0, s.coveredTripCount); assertEquals(1, s.unmatchedSessionCount); assertEquals(0.0, s.monitoredDrivingDuration, 0.0)
        assertNull(s.candidatesPerThousandMonitoredKm); assertEquals(0, s.reviewedCandidateCount); assertNull(s.realCollisionRatioAmongReviewed)

        val failed = CollisionShadowCoverageSummary.summarize(listOf(record("t", o, VehicleType.VOITURE, o, o + 60_000, 1)), listOf(trip),
            candidateEvidenceAvailable = false, observationEndedAtMs = o + 100_000)
        assertEquals(1, failed.candidateCount); assertNull(failed.candidatesPerThousandMonitoredKm)

        val empty = CollisionShadowCoverageRecord("e", "t", o, VehicleType.VOITURE, CollisionDetectionEngine.ALGORITHM_VERSION, o, o + 60_000, o + 60_000,
            CollisionShadowSessionEndReason.TRIP_ENDED, motionErrorCount = 1)
        val es = CollisionShadowCoverageSummary.summarize(listOf(empty), listOf(trip), observationEndedAtMs = o + 100_000)
        assertEquals(0, es.coveredTripCount); assertEquals(0.0, es.monitoringCoverageRatio!!, 0.0)
    }

    private fun calibrationSummary(gpsRatio: Double = 1.0): CollisionShadowCoverageSummary {
        val o = 100_000_000L
        val records = mutableListOf<CollisionShadowCoverageRecord>(); val trips = mutableListOf<CollisionShadowFinalizedTripEvidence>()
        val cands = mutableListOf<CollisionShadowCandidate>(); val ann = mutableListOf<CollisionShadowReviewAnnotation>()
        for (i in 0 until 100) {
            val start = o + i * 1_000_000L; val end = start + 600_000; val id = "trip-$i"
            records += record(id, start, VehicleType.VOITURE, start, end, if (i < 30) 1 else 0, gpsRatio)
            trips += CollisionShadowFinalizedTripEvidence(id, start, end, 600.0, 10.0, VehicleType.VOITURE)
            if (i < 30) {
                val c = candidate(start + 300_000).contextualized(id, VehicleType.VOITURE); cands += c
                if (i < 27) ann += CollisionShadowReviewAnnotation(c.id, CollisionShadowReviewLabel.ROAD_IMPACT, end + 1_000)
            }
        }
        return CollisionShadowCoverageSummary.summarize(records, trips, cands, ann, observationEndedAtMs = o + 100_000_000)
    }

    @Test fun calibrationPolicyPassesOnlyWithPredeclaredVolumeAndQuality() {
        val r = CollisionShadowCalibrationReportEnvelope.make(calibrationSummary(), CollisionDetectionEngine.ALGORITHM_VERSION, 500_000)
        assertEquals(CollisionShadowCalibrationGateStatus.PASSED, r.instrumentationStatus)
        assertEquals(CollisionShadowCalibrationGateStatus.PASSED, r.candidateReviewStatus)
        val m = r.payload["metrics"]!!.jsonObject
        assertEquals(100, m["eligibleTripCount"]!!.jsonPrimitive.int)
        assertEquals(1_000.0, m["estimatedMonitoredDistanceKm"]!!.jsonPrimitive.double, 1e-3)
        assertEquals(30, m["matchedCandidateCount"]!!.jsonPrimitive.int); assertEquals(27, m["reviewedCandidateCount"]!!.jsonPrimitive.int)
        assertTrue(r.hasValidIntegrity)
        val none = CollisionShadowCoverageSummary.summarize(emptyList())
        assertEquals(CollisionShadowCalibrationGateStatus.INSUFFICIENT_EVIDENCE, CollisionShadowCalibrationPolicy.CURRENT.instrumentationStatus(none))
        assertEquals(CollisionShadowCalibrationGateStatus.INSUFFICIENT_EVIDENCE, CollisionShadowCalibrationPolicy.CURRENT.candidateReviewStatus(none))
    }

    @Test fun calibrationPolicyFailsClosedAfterEnoughPoorQualityEvidence() {
        val s = calibrationSummary(0.5)
        assertEquals(CollisionShadowCalibrationGateStatus.FAILED, CollisionShadowCalibrationPolicy.CURRENT.instrumentationStatus(s))
        assertEquals(CollisionShadowCalibrationGateStatus.PASSED, CollisionShadowCalibrationPolicy.CURRENT.candidateReviewStatus(s))
    }

    @Test fun calibrationReportContainsNoTripIdentifiersAndDetectsTampering() {
        val text = CollisionShadowCalibrationReportEnvelope.make(calibrationSummary(), CollisionDetectionEngine.ALGORITHM_VERSION, 600_000).encoded()
        listOf("tripID", "trip-", "latitude", "longitude", "routePoints").forEach { assertFalse(it, text.contains(it)) }
        assertTrue(text.contains("sha256_integrity_is_not_authenticity"))
        assertTrue(CollisionShadowCalibrationReportEnvelope.decode(text).hasValidIntegrity)
        val tampered = text.replace("\"sessionCount\": 100", "\"sessionCount\": 999")
        assertNotEquals(text, tampered)
        assertFalse(CollisionShadowCalibrationReportEnvelope.decode(tampered).hasValidIntegrity)
    }
}
