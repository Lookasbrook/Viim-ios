package com.yamstack.viim.safety

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Portage de CollisionEventIntakeTests.swift (13 cas, dates en millisecondes). */
class CollisionEventIntakeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 2_000_000_000_000L

    private fun evidence(eventMs: Long, receivedMs: Long, lat: Double? = null, lon: Double? = null) =
        CollisionEventEvidence.of(CollisionEventSource.SAFETY_KIT, eventMs, receivedMs, lat, lon)
    private fun file() = File(tmp.newFolder(), "collision-inbox.json")
    private fun coordinator(f: File, at: Long) = CollisionEventCoordinator(CollisionEventJournal(f), { at }, allowSimulated = true)
    private inline fun <reified T : Throwable> assertThrowsReason(reason: String, crossinline block: () -> Unit) {
        val e = assertThrows(Throwable::class.java) { block() }
        val r = when (e) { is CollisionEventJournal.IntegrityError -> e.reason; is CollisionEventIntakeTransitionError -> e.reason.name; else -> e.toString() }
        assertTrue(e is T); assertEquals(reason, r)
    }

    @Test fun identityIsStableAcrossReplayAndSeparatedBySource() {
        val first = evidence(now + 123, now)
        val replay = evidence(now + 123, now + 30_000)
        val simulated = CollisionEventEvidence.of(CollisionEventSource.SIMULATED_TEST, now + 123, now)
        assertEquals(first.id, replay.id)
        assertTrue(first.representsSameSourceEvent(replay))
        assertNotEquals(first.id, simulated.id)
        assertTrue(first.isStructurallyValid)
    }

    @Test fun journalDeduplicatesReplayAcrossInstancesWithoutExtendingDeadline() {
        val f = file()
        val first = CollisionEventIntakeRecord.create(evidence(now, now))
        CollisionEventJournal(f).apply { ingest(first, now); beginUserDecision(first.id, now) }
        val replayEvidence = evidence(now, now + 30_000)
        val relaunched = CollisionEventJournal(f)
        val stored = relaunched.ingest(CollisionEventIntakeRecord.create(replayEvidence), replayEvidence.receivedAtMs)
        assertEquals(1, relaunched.load().size)
        assertEquals(CollisionEventIntakePhase.AWAITING_USER_DECISION, stored.phase)
        assertEquals(now + 60_000, stored.decisionDeadlineMs)
        assertEquals(now, stored.evidence.receivedAtMs)
    }

    @Test fun conflictingReplayFailsClosedAndKeepsOriginalBytes() {
        val f = file()
        val original = CollisionEventIntakeRecord.create(evidence(now, now))
        val journal = CollisionEventJournal(f)
        journal.ingest(original, now)
        val bytes = f.readBytes()
        val conflict = CollisionEventIntakeRecord.create(evidence(now, now + 1_000, 45.0, -73.0))
        assertThrowsReason<CollisionEventJournal.IntegrityError>("conflictingIdentifier") { journal.ingest(conflict, now + 1_000) }
        assertFalse(journal.storageAvailable)
        assertArrayEquals(bytes, f.readBytes())
        assertEquals(listOf(original), CollisionEventJournal(f).load())
    }

    @Test fun evidenceAcceptsNoPositionAndRejectsPartialOrInvalidCoordinates() {
        assertTrue(evidence(now, now).isStructurallyValid)
        assertFalse(evidence(now, now, 45.0).isStructurallyValid)
        assertFalse(evidence(now, now, Double.NaN, -73.0).isStructurallyValid)
        assertFalse(evidence(now, now, 91.0, -73.0).isStructurallyValid)
    }

    @Test fun coordinatorPersistsBeforePublishingPendingState() {
        val f = file()
        val c = coordinator(f, now)
        var published: CollisionEventCoordinatorState? = null
        c.onStateChange = { s ->
            assertEquals(CollisionEventIntakePhase.AWAITING_USER_DECISION, CollisionEventJournal(f).load().firstOrNull()?.phase)
            published = s
        }
        c.receive(evidence(now, now))
        val pending = published as CollisionEventCoordinatorState.Pending
        assertEquals(now + 60_000, pending.record.decisionDeadlineMs)
    }

    @Test fun storageFailureNeverPublishesPendingState() {
        val blocking = File(tmp.newFolder(), "not-a-directory").apply { writeText("block") }
        val journal = CollisionEventJournal(File(blocking, "inbox.json"))
        val c = CollisionEventCoordinator(journal, { now }, allowSimulated = true)
        c.receive(evidence(now, now))
        assertEquals(CollisionEventCoordinatorState.StorageUnavailable, c.state)
        assertFalse(journal.storageAvailable)
        assertEquals("block", blocking.readText())
    }

    @Test fun historicalAndFarFutureEventsNeverOpenANewDecisionWindow() {
        val old = coordinator(file(), now)
        old.receive(evidence(now - 301_000, now))
        val expired = (old.state as CollisionEventCoordinatorState.Terminal).record
        assertEquals(CollisionEventIntakePhase.EXPIRED_NO_DECISION, expired.phase)
        assertEquals(now, expired.decisionDeadlineMs)

        val futureFile = file()
        val future = coordinator(futureFile, now)
        future.receive(evidence(now + 301_000, now))
        assertEquals(CollisionEventCoordinatorState.InvalidEvent, future.state)
        assertTrue(CollisionEventJournal(futureFile).load().isEmpty())
    }

    @Test fun relaunchRestoresDeadlineAndExpiresWithoutExtendingIt() {
        val f = file()
        coordinator(f, now).receive(evidence(now, now))
        val relaunched = coordinator(f, now + 30_000).apply { restore() }
        assertEquals(now + 60_000, (relaunched.state as CollisionEventCoordinatorState.Pending).record.decisionDeadlineMs)
        val after = coordinator(f, now + 61_000).apply { restore() }
        val expired = (after.state as CollisionEventCoordinatorState.Terminal).record
        assertEquals(CollisionEventIntakePhase.EXPIRED_NO_DECISION, expired.phase)
        assertEquals(now + 60_000, expired.decisionDeadlineMs)
    }

    @Test fun cancellationIsIdempotentAndHelpRequestIsTerminal() {
        val record = CollisionEventIntakeRecord.create(evidence(now, now))
        val journal = CollisionEventJournal(file())
        journal.ingest(record, now); journal.beginUserDecision(record.id, now)
        val cancelled = journal.cancel(record.id, now + 10_000)
        assertEquals(cancelled, journal.cancel(record.id, now + 20_000))
        assertThrowsReason<CollisionEventIntakeTransitionError>("INVALID_TRANSITION") { journal.requestHelp(record.id, now + 20_000) }

        val help = CollisionEventIntakeRecord.create(evidence(now + 100_000, now + 100_000))
        val helpJournal = CollisionEventJournal(file())
        helpJournal.ingest(help, help.evidence.receivedAtMs); helpJournal.beginUserDecision(help.id, help.evidence.receivedAtMs)
        val requested = helpJournal.requestHelp(help.id, help.evidence.receivedAtMs + 10_000)
        assertEquals(CollisionEventIntakePhase.HELP_REQUESTED, requested.phase)
        assertTrue(requested.phase.isTerminal)
    }

    @Test fun lateDecisionExpiresInsteadOfReportingStorageFailure() {
        val f = file()
        val c = coordinator(f, now)
        c.receive(evidence(now, now))
        c.requestHelpForCurrent(now + 60_000)
        val expired = (c.state as CollisionEventCoordinatorState.Terminal).record
        assertEquals(CollisionEventIntakePhase.EXPIRED_NO_DECISION, expired.phase)
        assertEquals(now + 60_000, expired.updatedAtMs)
        assertTrue(CollisionEventJournal(f).storageAvailable)
    }

    @Test fun corruptOrOversizedJournalIsNeverOverwritten() {
        val malformed = file().apply { writeText("{not-json") }
        assertThrowsReason<CollisionEventJournal.IntegrityError>("malformed") { CollisionEventJournal(malformed).load() }
        assertEquals("{not-json", malformed.readText())
        val oversized = file().apply { writeBytes(ByteArray(17) { 0x41 }) }
        assertThrowsReason<CollisionEventJournal.IntegrityError>("oversized") { CollisionEventJournal(oversized, maximumFileBytes = 16).load() }
        assertEquals(17, oversized.length().toInt())
    }

    @Test fun boundedJournalNeverEvictsPendingRecord() {
        val f = file()
        val first = CollisionEventIntakeRecord.create(evidence(now, now))
        val second = CollisionEventIntakeRecord.create(evidence(now + 10_000, now + 10_000))
        val journal = CollisionEventJournal(f, maximumRecordCount = 1)
        journal.ingest(first, now)
        assertThrowsReason<CollisionEventJournal.IntegrityError>("tooManyRecords") { journal.ingest(second, now + 10_000) }
        assertEquals(listOf(first), CollisionEventJournal(f).load())
    }

    @Test fun inboxCannotChangePublicCollisionReadinessAndReleaseRejectsSimulation() {
        val snapshot = ProtectionReadinessSnapshot.evaluate(LocationReadiness.READY, true, true, emptyList(), true)
        assertEquals(CollisionProtection.UNAVAILABLE, snapshot.automaticCollision)
        val release = CollisionEventCoordinator(CollisionEventJournal(file()), { now }, allowSimulated = false)
        release.receive(CollisionEventEvidence.of(CollisionEventSource.SIMULATED_TEST, now, now))
        assertEquals(CollisionEventCoordinatorState.InvalidEvent, release.state)
    }
}
