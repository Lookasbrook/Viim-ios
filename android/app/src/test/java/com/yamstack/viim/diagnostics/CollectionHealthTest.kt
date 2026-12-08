package com.yamstack.viim.diagnostics

import com.yamstack.viim.diagnostics.CollectionHealthEventKind.*
import com.yamstack.viim.safety.LocationReadiness
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Portage de CollectionHealthTests.swift (43 cas, horloges en millisecondes). */
class CollectionHealthTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 2_000_000_000_000L
    private val uptime = 2_000_000_000L
    private val boot = now - uptime
    private val day = 86_400_000L

    private fun s(sec: Long) = sec * 1000
    private fun event(kind: CollectionHealthEventKind, secAgo: Long, outcome: CollectionHealthTripOutcome? = null) =
        CollectionHealthEvent(occurredAtMs = now - s(secAgo), systemUptimeMs = uptime - s(secAgo), bootAnchorMs = boot, kind = kind, tripOutcome = outcome)
    private fun outcome(o: CollectionHealthTripOutcome, secAgo: Long) = CollectionHealthEvent(occurredAtMs = now - s(secAgo),
        systemUptimeMs = uptime - s(secAgo), bootAnchorMs = boot, kind = TRIP_OUTCOME, tripOutcome = o)
    private fun failure(f: CollectionHealthPersistenceFailure, secAgo: Long) = CollectionHealthEvent(occurredAtMs = now - s(secAgo),
        systemUptimeMs = uptime - s(secAgo), bootAnchorMs = boot, kind = PERSISTENCE_FAILURE, persistenceFailure = f)
    private fun evaluate(events: List<CollectionHealthEvent>, readiness: LocationReadiness = LocationReadiness.READY, storage: Boolean = true, stale: Boolean = false) =
        CollectionHealthSnapshot.evaluate(events, readiness, storage, stale, now, uptime, boot)

    private inner class Fixture(maxEvents: Int = CollectionHealthJournal.DEFAULT_MAX_EVENTS, maxBytes: Int = CollectionHealthJournal.DEFAULT_MAX_BYTES) {
        val dir: File = tmp.newFolder()
        val file = File(dir, "ViimCollectionHealth.json")
        val journal = CollectionHealthJournal(file, maxEvents, maxBytes)
        fun quarantined() = dir.listFiles()!!.filter { it.name.contains(".corrupt-") }
    }

    private val plainKinds = listOf(TRACKING_READY, TRACKING_NOT_READY, PASSIVE_WAKEUP_RECEIVED, MOTION_MOVEMENT_DETECTED, LOCATION_BATCH_RECEIVED, ACCEPTED_SAMPLE, TRIP_STARTED)

    @Test fun eventSchemaRejectsPayloadThatDoesNotMatchKind() {
        assertFalse(event(ACCEPTED_SAMPLE, 0, CollectionHealthTripOutcome.PERSISTED).isStructurallyValid)
        assertFalse(event(TRIP_OUTCOME, 0).isStructurallyValid)
        assertTrue(outcome(CollectionHealthTripOutcome.PERSISTED, 0).isStructurallyValid)
    }

    @Test fun journalRoundTripsEveryEventWithoutPIIFields() {
        val f = Fixture()
        val events = plainKinds.mapIndexed { i, k -> event(k, (plainKinds.size - i) * 301L) } +
            listOf(outcome(CollectionHealthTripOutcome.PERSISTED, 150), failure(CollectionHealthPersistenceFailure.TRIP_STORE_WRITE, 0))
        events.forEach { f.journal.append(it, now) }
        assertEquals(events.sortedWith(CollectionHealthJournal.ORDER), f.journal.load(now))
        val json = f.file.readText().lowercase()
        listOf("latitude", "longitude", "coordinate", "phone", "contact", "speed").forEach { assertFalse(it, json.contains(it)) }
    }

    @Test fun journalCoalescesLocationAndAcceptedSampleHeartbeatsIndependently() {
        val j = Fixture().journal
        j.append(event(LOCATION_BATCH_RECEIVED, 600), now); j.append(event(ACCEPTED_SAMPLE, 590), now)
        j.append(event(LOCATION_BATCH_RECEIVED, 500), now); j.append(event(ACCEPTED_SAMPLE, 490), now); j.append(event(ACCEPTED_SAMPLE, 289), now)
        val stored = j.load(now)
        assertEquals(1, stored.count { it.kind == LOCATION_BATCH_RECEIVED })
        assertEquals(2, stored.count { it.kind == ACCEPTED_SAMPLE })
    }

    @Test fun journalCoalescesStrongMotionHeartbeats() {
        val j = Fixture().journal
        listOf(600L, 500L, 299L).forEach { j.append(event(MOTION_MOVEMENT_DETECTED, it), now) }
        assertEquals(2, j.load(now).count { it.kind == MOTION_MOVEMENT_DETECTED })
    }

    @Test fun journalBoundsRecentDetailWhilePreservingObservationAnchor() {
        val j = Fixture(maxEvents = 3).journal
        j.append(event(TRACKING_READY, CollectionHealthJournal.RETENTION_MS / 1000 + 1), now)
        j.append(event(TRACKING_READY, 4), now); j.append(event(PASSIVE_WAKEUP_RECEIVED, 3), now)
        j.append(event(MOTION_MOVEMENT_DETECTED, 2), now); j.append(event(TRIP_STARTED, 1), now)
        assertEquals(listOf(TRACKING_READY, MOTION_MOVEMENT_DETECTED, TRIP_STARTED), j.load(now).map { it.kind })
    }

    @Test fun journalWriteFailureIsImmediatelyExposedAsStorageUnavailable() {
        val j = Fixture(maxBytes = 1).journal
        assertThrows(Exception::class.java) { j.append(event(TRACKING_READY, 0), now) }
        assertFalse(j.storageAvailable)
    }

    @Test fun journalQuarantinesMalformedJSON() {
        val f = Fixture(); f.file.writeText("not-json")
        assertThrows(CollectionHealthJournal.IntegrityError.Malformed::class.java) { f.journal.load(now) }
        assertFalse(f.file.exists()); assertEquals(1, f.quarantined().size)
    }

    @Test fun journalQuarantinesOversizedInput() {
        val f = Fixture(maxBytes = 32); f.file.writeBytes(ByteArray(33) { 0x41 })
        assertThrows(CollectionHealthJournal.IntegrityError.Oversized::class.java) { f.journal.load(now) }
        assertEquals(1, f.quarantined().size)
    }

    @Test fun appendAfterCorruptionKeepsAVisiblePersistenceFailure() {
        val f = Fixture(); f.file.writeText("not-json")
        f.journal.append(event(TRACKING_READY, 0), now)
        assertTrue(f.journal.load(now).any { it.kind == PERSISTENCE_FAILURE && it.persistenceFailure == CollectionHealthPersistenceFailure.HEALTH_JOURNAL_READ })
        assertEquals(1, f.quarantined().size)
    }

    @Test fun journalRejectsInvalidEventWithoutReplacingExistingEvidence() {
        val j = Fixture().journal
        val valid = event(TRACKING_READY, 10); j.append(valid, now)
        assertThrows(CollectionHealthJournal.IntegrityError.InvalidEvent::class.java) { j.append(event(TRIP_OUTCOME, 0), now) }
        assertEquals(listOf(valid), j.load(now))
    }

    @Test fun journalIsThreadSafeAndKeepsAllNonHeartbeatEvents() {
        val j = Fixture(maxEvents = 64).journal
        val pool = Executors.newFixedThreadPool(8)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        repeat(40) { i -> pool.execute { try { j.append(event(TRIP_STARTED, i.toLong()), now) } catch (e: Throwable) { errors.add(e) } } }
        pool.shutdown(); assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertTrue(errors.isEmpty()); assertEquals(40, j.load(now).size)
    }

    @Test fun storageUnavailableHasHighestPriority() =
        assertEquals(CollectionHealthState.Unavailable, evaluate(listOf(outcome(CollectionHealthTripOutcome.FAILED_RETRYABLE, 60)), LocationReadiness.PERMISSION_DENIED, false, true).state)

    @Test fun configurationRequiredPrecedesPersistenceAndMovementFailures() = assertEquals(
        CollectionHealthState.ConfigurationRequired(LocationReadiness.FOREGROUND_ONLY),
        evaluate(listOf(outcome(CollectionHealthTripOutcome.FAILED_RETRYABLE, 600), event(MOTION_MOVEMENT_DETECTED, 301)), LocationReadiness.FOREGROUND_ONLY, stale = true).state)

    private val twoDays = listOf(event(MOTION_MOVEMENT_DETECTED, 90_000), event(MOTION_MOVEMENT_DETECTED, 3_600))

    @Test fun stallFlaggedWhenDrivingRecursUnderForegroundOnly() {
        val snap = evaluate(twoDays, LocationReadiness.FOREGROUND_ONLY)
        assertTrue(snap.isBackgroundCaptureStalled)
        assertEquals(CollectionHealthState.ConfigurationRequired(LocationReadiness.FOREGROUND_ONLY), snap.state)
    }
    @Test fun stallCountsTripStartedAsDrivingEvidence() =
        assertTrue(evaluate(listOf(event(TRIP_STARTED, 180_000), event(TRIP_STARTED, 3_600)), LocationReadiness.BACKGROUND_REFRESH_DISABLED).isBackgroundCaptureStalled)
    @Test fun stallNotFlaggedWhenReady() = assertFalse(evaluate(twoDays).isBackgroundCaptureStalled)
    @Test fun stallNeedsTwoDistinctDays() = assertFalse(evaluate(listOf(event(MOTION_MOVEMENT_DETECTED, 7_200), event(MOTION_MOVEMENT_DETECTED, 3_600)), LocationReadiness.FOREGROUND_ONLY).isBackgroundCaptureStalled)
    @Test fun stallNotFlaggedWithoutDrivingEvidence() = assertFalse(evaluate(listOf(event(TRACKING_NOT_READY, 90_000), event(PASSIVE_WAKEUP_RECEIVED, 3_600)), LocationReadiness.FOREGROUND_ONLY).isBackgroundCaptureStalled)
    @Test fun stallIgnoresTransientPassiveWakeupPending() = assertFalse(evaluate(twoDays, LocationReadiness.PASSIVE_WAKEUP_PENDING).isBackgroundCaptureStalled)
    @Test fun stallSuppressedWhenStorageUnavailable() {
        val snap = evaluate(twoDays, LocationReadiness.FOREGROUND_ONLY, storage = false)
        assertFalse(snap.isBackgroundCaptureStalled); assertEquals(CollectionHealthState.Unavailable, snap.state)
    }

    @Test fun staleActiveDraftPrecedesRetryableFailure() = assertEquals(CollectionHealthState.PersistenceAtRisk(CollectionHealthPersistenceRisk.STALE_ACTIVE_DRAFT),
        evaluate(listOf(outcome(CollectionHealthTripOutcome.FAILED_RETRYABLE, 600)), stale = true).state)
    @Test fun unresolvedRetryableOutcomeIsPersistenceRisk() = assertEquals(CollectionHealthState.PersistenceAtRisk(CollectionHealthPersistenceRisk.FAILED_RETRYABLE),
        evaluate(listOf(outcome(CollectionHealthTripOutcome.FAILED_RETRYABLE, 60))).state)
    @Test fun laterSuccessfulOutcomeResolvesRetryableOutcome() {
        val ok = outcome(CollectionHealthTripOutcome.PERSISTED, 30)
        assertEquals(CollectionHealthState.RecentlyObserved(ok.occurredAtMs), evaluate(listOf(outcome(CollectionHealthTripOutcome.FAILED_RETRYABLE, 60), ok)).state)
    }
    @Test fun recoveredOutcomeDoesNotRefreshLiveCollectionHealth() {
        val snap = evaluate(listOf(outcome(CollectionHealthTripOutcome.RECOVERED, 30)))
        assertEquals(CollectionHealthState.AwaitingFirstEvidence, snap.state); assertEquals(1, snap.summary.recoveredTripCount)
    }
    @Test fun recoveredOutcomeKeepsRecoveryTimeAndOriginalEvidenceSeparate() {
        val r = CollectionHealthEvent(occurredAtMs = now - 60_000, evidenceAtMs = now - 10 * day, systemUptimeMs = uptime - 60_000, bootAnchorMs = boot,
            kind = TRIP_OUTCOME, tripOutcome = CollectionHealthTripOutcome.RECOVERED)
        val snap = evaluate(listOf(r))
        assertEquals(CollectionHealthState.AwaitingFirstEvidence, snap.state); assertEquals(1, snap.summary.recoveredTripCount); assertNull(snap.lastSuccessfulTripAtMs)
    }
    @Test fun persistenceFailureCannotBeClearedByLaterGpsSample() {
        val risk = CollectionHealthState.PersistenceAtRisk(CollectionHealthPersistenceRisk.PERSISTENCE_FAILURE)
        assertEquals(risk, evaluate(listOf(event(ACCEPTED_SAMPLE, 120), failure(CollectionHealthPersistenceFailure.TRIP_STORE_WRITE, 60))).state)
        assertEquals(risk, evaluate(listOf(failure(CollectionHealthPersistenceFailure.TRIP_STORE_WRITE, 60), event(ACCEPTED_SAMPLE, 30))).state)
    }
    @Test fun movementWithoutSampleIsNotFailureBeforeFiveMinutes() = assertEquals(CollectionHealthState.AwaitingFirstEvidence, evaluate(listOf(event(MOTION_MOVEMENT_DETECTED, 299))).state)
    @Test fun movementWithoutSampleBecomesProbableLossAtFiveMinutes() {
        val m = event(MOTION_MOVEMENT_DETECTED, 300)
        assertEquals(CollectionHealthState.ProbableDataLoss(m.occurredAtMs), evaluate(listOf(m)).state)
    }
    @Test fun repeatedMovementHeartbeatsDoNotPostponeProbableLoss() {
        val first = event(MOTION_MOVEMENT_DETECTED, 600)
        assertEquals(CollectionHealthState.ProbableDataLoss(first.occurredAtMs), evaluate(listOf(first, event(MOTION_MOVEMENT_DETECTED, 10))).state)
    }
    @Test fun acceptedSampleAfterMovementClearsProbableLoss() {
        val sample = event(ACCEPTED_SAMPLE, 60)
        assertEquals(CollectionHealthState.ReceivingFreshSamples(sample.occurredAtMs), evaluate(listOf(event(MOTION_MOVEMENT_DETECTED, 600), sample)).state)
    }
    @Test fun locationBatchWithoutAcceptedSampleDoesNotClearProbableLoss() {
        val m = event(MOTION_MOVEMENT_DETECTED, 600)
        assertEquals(CollectionHealthState.ProbableDataLoss(m.occurredAtMs), evaluate(listOf(m, event(LOCATION_BATCH_RECEIVED, 60))).state)
    }
    private fun divergentSample() = CollectionHealthEvent(occurredAtMs = now - 60_000, systemUptimeMs = uptime - 60_000, bootAnchorMs = boot + 3_600_000, kind = ACCEPTED_SAMPLE)
    @Test fun clockDivergentSampleDoesNotClearMovementLoss() {
        val m = event(MOTION_MOVEMENT_DETECTED, 600)
        assertEquals(CollectionHealthState.ProbableDataLoss(m.occurredAtMs), evaluate(listOf(m, divergentSample())).state)
    }
    @Test fun freshSampleMustBeStrictlyYoungerThanTwentyFourHours() {
        val fresh = event(ACCEPTED_SAMPLE, 86_399); val boundary = event(ACCEPTED_SAMPLE, 86_400)
        assertEquals(CollectionHealthState.ReceivingFreshSamples(fresh.occurredAtMs), evaluate(listOf(fresh)).state)
        assertEquals(CollectionHealthState.RecentlyObserved(boundary.occurredAtMs), evaluate(listOf(boundary)).state)
    }
    @Test fun successfulHistoricalOutcomeIsRecentForStrictlyLessThanSevenDays() {
        val recent = outcome(CollectionHealthTripOutcome.PERSISTED, 7 * 86_400 - 1)
        assertEquals(CollectionHealthState.RecentlyObserved(recent.occurredAtMs), evaluate(listOf(recent)).state)
    }
    @Test fun evidenceAtSevenDaysIsNoLongerRecent() {
        val old = outcome(CollectionHealthTripOutcome.PERSISTED, 7 * 86_400)
        assertEquals(CollectionHealthState.NoRecentEvidence(old.occurredAtMs), evaluate(listOf(old)).state)
    }
    @Test fun noEvidenceAwaitsFirstProofAndRejectedTripDoesNotCount() {
        assertEquals(CollectionHealthState.AwaitingFirstEvidence, evaluate(emptyList()).state)
        assertEquals(CollectionHealthState.AwaitingFirstEvidence, evaluate(listOf(outcome(CollectionHealthTripOutcome.REJECTED, 60))).state)
    }
    @Test fun readyForMoreThanTwentyFourHoursWithoutEvidenceIsVisible() =
        assertEquals(CollectionHealthState.NoRecentEvidence(null), evaluate(listOf(event(TRACKING_READY, 86_400))).state)
    @Test fun journalKeepsObservationAnchorBeyondSevenDayWindow() {
        val j = Fixture().journal
        val started = event(TRACKING_READY, 8 * 86_400)
        j.append(started, started.occurredAtMs)
        val events = j.load(now)
        assertEquals(listOf(started), events)
        assertEquals(CollectionHealthState.NoRecentEvidence(null), evaluate(events).state)
    }
    @Test fun futureDatedSampleIsNeverFresh() = assertEquals(CollectionHealthState.AwaitingFirstEvidence, evaluate(listOf(event(ACCEPTED_SAMPLE, -60))).state)
    @Test fun clockDivergenceDemotesSampleFromFreshEvidence() {
        val sample = divergentSample()
        assertEquals(CollectionHealthState.ClockUntrusted(sample.occurredAtMs), evaluate(listOf(sample)).state)
    }
    @Test fun previousBootEvidenceIsHistoricalButNeverFresh() {
        val sample = CollectionHealthEvent(occurredAtMs = now - 60_000, systemUptimeMs = 10_000, bootAnchorMs = boot - 3_600_000, kind = ACCEPTED_SAMPLE)
        assertEquals(CollectionHealthState.ClockUntrusted(sample.occurredAtMs), evaluate(listOf(sample)).state)
    }
    @Test fun summaryCountsEachOutcomeWithoutTreatingRejectAsSuccess() {
        val sm = evaluate(listOf(event(PASSIVE_WAKEUP_RECEIVED, 90), event(LOCATION_BATCH_RECEIVED, 80), event(ACCEPTED_SAMPLE, 70), event(TRIP_STARTED, 60),
            outcome(CollectionHealthTripOutcome.PERSISTED, 50), outcome(CollectionHealthTripOutcome.REJECTED, 40), outcome(CollectionHealthTripOutcome.RECOVERED, 30),
            outcome(CollectionHealthTripOutcome.FAILED_RETRYABLE, 20), failure(CollectionHealthPersistenceFailure.ACTIVE_TRIP_JOURNAL_WRITE, 10))).summary
        assertEquals(CollectionHealthWindowSummary(1, 1, 1, 1, 1, 1, 1, 1, 1), sm)
    }
}
