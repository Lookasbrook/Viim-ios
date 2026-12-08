package com.yamstack.viim.safety

import com.yamstack.viim.BuildConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/*
 * Portage de `CollisionEventIntake.swift` : boîte de réception locale durable. Comme sur iOS, aucune
 * source système n'y est branchée dans ce build, et l'orchestrateur ne possède ni transport, ni
 * notification, ni minuteur d'escalade. Aucune alerte automatique n'est possible.
 */

/** `SAFETY_KIT` conserve l'identité iOS ; aucune source Android équivalente n'est branchée. */
enum class CollisionEventSource(val storage: String) { SAFETY_KIT("safetyKit"), SIMULATED_TEST("simulatedTest") }

/** Preuve minimale : ni contact, ni fiche médicale, ni trace GPS, ni promesse de livraison. Dates en ms. */
@Serializable
data class CollisionEventEvidence(
    val eventID: String, val source: CollisionEventSource, val sourceEventDateMs: Long, val receivedAtMs: Long,
    val latitude: Double? = null, val longitude: Double? = null, val schemaVersion: Int = SCHEMA_VERSION
) {
    val id get() = eventID
    val isStructurallyValid: Boolean get() {
        val absent = latitude == null && longitude == null
        val valid = latitude != null && longitude != null && latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0
        return schemaVersion == SCHEMA_VERSION && eventID == deterministicID(source, sourceEventDateMs) && (absent || valid)
    }

    /** Un rejeu arrive plus tard (autre `receivedAt`) sans être un conflit ; une position différente l'est. */
    fun representsSameSourceEvent(o: CollisionEventEvidence) = source == o.source && sourceEventDateMs == o.sourceEventDateMs &&
        latitude == o.latitude && longitude == o.longitude && schemaVersion == o.schemaVersion

    companion object {
        const val SCHEMA_VERSION = 1
        fun of(source: CollisionEventSource, sourceEventDateMs: Long, receivedAtMs: Long, latitude: Double? = null, longitude: Double? = null) =
            CollisionEventEvidence(deterministicID(source, sourceEventDateMs), source, sourceEventDateMs, receivedAtMs, latitude, longitude)

        /** Identité déterministe type v5 (SHA-256 tronqué), identique à iOS. */
        fun deterministicID(source: CollisionEventSource, sourceEventDateMs: Long): String {
            val b = MessageDigest.getInstance("SHA-256").digest("viim-collision-event-v1|${source.storage}|$sourceEventDateMs".encodeToByteArray()).copyOf(16)
            b[6] = ((b[6].toInt() and 0x0F) or 0x50).toByte(); b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte()
            val bb = ByteBuffer.wrap(b)
            return UUID(bb.long, bb.long).toString().uppercase()
        }
    }
}

enum class CollisionEventIntakePhase {
    RECEIVED, AWAITING_USER_DECISION, CANCELLED_BY_USER, HELP_REQUESTED, EXPIRED_NO_DECISION;
    val isTerminal get() = this == CANCELLED_BY_USER || this == HELP_REQUESTED || this == EXPIRED_NO_DECISION
}

class CollisionEventIntakeTransitionError(val reason: Reason) : Exception(reason.name) {
    enum class Reason { INVALID_EVIDENCE, INVALID_DEADLINE, INVALID_TRANSITION, NON_MONOTONIC_TIMESTAMP, DECISION_WINDOW_CLOSED, DECISION_WINDOW_OPEN }
}

@Serializable
data class CollisionEventIntakeRecord(val evidence: CollisionEventEvidence, val decisionDeadlineMs: Long, val phase: CollisionEventIntakePhase, val updatedAtMs: Long) {
    val id get() = evidence.id

    val isStructurallyValid: Boolean get() {
        if (!evidence.isStructurallyValid || decisionDeadlineMs < evidence.receivedAtMs || decisionDeadlineMs - evidence.receivedAtMs > MAX_DECISION_WINDOW_MS ||
            updatedAtMs < evidence.receivedAtMs) return false
        return when (phase) {
            CollisionEventIntakePhase.RECEIVED -> updatedAtMs == evidence.receivedAtMs
            CollisionEventIntakePhase.AWAITING_USER_DECISION, CollisionEventIntakePhase.CANCELLED_BY_USER, CollisionEventIntakePhase.HELP_REQUESTED -> updatedAtMs < decisionDeadlineMs
            CollisionEventIntakePhase.EXPIRED_NO_DECISION -> updatedAtMs >= decisionDeadlineMs
        }
    }

    private fun fail(r: CollisionEventIntakeTransitionError.Reason): Nothing = throw CollisionEventIntakeTransitionError(r)
    private fun decide(at: Long, target: CollisionEventIntakePhase, allowed: Set<CollisionEventIntakePhase>): CollisionEventIntakeRecord {
        if (phase == target) return this
        if (phase !in allowed) fail(CollisionEventIntakeTransitionError.Reason.INVALID_TRANSITION)
        if (at < updatedAtMs) fail(CollisionEventIntakeTransitionError.Reason.NON_MONOTONIC_TIMESTAMP)
        if (target == CollisionEventIntakePhase.EXPIRED_NO_DECISION) { if (at < decisionDeadlineMs) fail(CollisionEventIntakeTransitionError.Reason.DECISION_WINDOW_OPEN) }
        else if (at >= decisionDeadlineMs) fail(CollisionEventIntakeTransitionError.Reason.DECISION_WINDOW_CLOSED)
        return copy(phase = target, updatedAtMs = at)
    }
    private val open = setOf(CollisionEventIntakePhase.RECEIVED, CollisionEventIntakePhase.AWAITING_USER_DECISION)
    fun beginUserDecision(at: Long) = decide(at, CollisionEventIntakePhase.AWAITING_USER_DECISION, setOf(CollisionEventIntakePhase.RECEIVED))
    fun cancel(at: Long) = decide(at, CollisionEventIntakePhase.CANCELLED_BY_USER, open)
    fun requestHelp(at: Long) = decide(at, CollisionEventIntakePhase.HELP_REQUESTED, open)
    fun expire(at: Long) = decide(at, CollisionEventIntakePhase.EXPIRED_NO_DECISION, open)

    companion object {
        const val MAX_DECISION_WINDOW_MS = 60_000L
        fun create(evidence: CollisionEventEvidence, decisionDeadlineMs: Long = evidence.receivedAtMs + MAX_DECISION_WINDOW_MS): CollisionEventIntakeRecord {
            if (!evidence.isStructurallyValid) throw CollisionEventIntakeTransitionError(CollisionEventIntakeTransitionError.Reason.INVALID_EVIDENCE)
            if (decisionDeadlineMs < evidence.receivedAtMs || decisionDeadlineMs - evidence.receivedAtMs > MAX_DECISION_WINDOW_MS)
                throw CollisionEventIntakeTransitionError(CollisionEventIntakeTransitionError.Reason.INVALID_DEADLINE)
            return CollisionEventIntakeRecord(evidence, decisionDeadlineMs, CollisionEventIntakePhase.RECEIVED, evidence.receivedAtMs)
        }
    }
}

interface CollisionEventJournaling {
    val storageAvailable: Boolean
    fun load(): List<CollisionEventIntakeRecord>
    fun ingest(record: CollisionEventIntakeRecord, nowMs: Long): CollisionEventIntakeRecord
    fun beginUserDecision(id: String, atMs: Long): CollisionEventIntakeRecord
    fun cancel(id: String, atMs: Long): CollisionEventIntakeRecord
    fun requestHelp(id: String, atMs: Long): CollisionEventIntakeRecord
    fun expire(id: String, atMs: Long): CollisionEventIntakeRecord
    fun expireDue(atMs: Long): List<CollisionEventIntakeRecord>
}

class CollisionEventJournal(private val file: File, maximumRecordCount: Int = 128, maximumFileBytes: Int = 256_000) : CollisionEventJournaling {
    class IntegrityError(val reason: String) : Exception(reason)
    @Serializable private data class Payload(val schemaVersion: Int, val records: List<CollisionEventIntakeRecord>)

    private val maxRecords = max(1, maximumRecordCount)
    private val maxBytes = max(1, maximumFileBytes)
    private val json = Json { encodeDefaults = true }
    @Volatile private var available = true
    override val storageAvailable get() = available

    override fun load() = locked { loadUnlocked() }

    override fun ingest(record: CollisionEventIntakeRecord, nowMs: Long) = locked {
        if (!record.isStructurallyValid || record.phase != CollisionEventIntakePhase.RECEIVED) throw IntegrityError("invalidRecord")
        val records = loadUnlocked().toMutableList()
        records.firstOrNull { it.id == record.id }?.let {
            if (!it.evidence.representsSameSourceEvent(record.evidence)) throw IntegrityError("conflictingIdentifier")
            return@locked it
        }
        records.removeAll { it.phase.isTerminal && it.updatedAtMs < nowMs - TERMINAL_RETENTION_MS }
        if (records.size >= maxRecords) throw IntegrityError("tooManyRecords")
        records.add(record); writeUnlocked(records); record
    }

    override fun beginUserDecision(id: String, atMs: Long) = transition(id) { it.beginUserDecision(atMs) }
    override fun cancel(id: String, atMs: Long) = transition(id) { it.cancel(atMs) }
    override fun requestHelp(id: String, atMs: Long) = transition(id) { it.requestHelp(atMs) }
    override fun expire(id: String, atMs: Long) = transition(id) { it.expire(atMs) }

    override fun expireDue(atMs: Long) = locked {
        var changed = false
        val records = loadUnlocked().map { r -> if (!r.phase.isTerminal && r.decisionDeadlineMs <= atMs) { changed = true; r.expire(atMs) } else r }
        if (changed) writeUnlocked(records)
        sorted(records)
    }

    private fun transition(id: String, mutation: (CollisionEventIntakeRecord) -> CollisionEventIntakeRecord) = locked {
        val records = loadUnlocked().toMutableList()
        val i = records.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: throw IntegrityError("recordNotFound")
        records[i] = mutation(records[i])
        if (!records[i].isStructurallyValid) throw IntegrityError("invalidRecord")
        writeUnlocked(records); records[i]
    }

    private fun loadUnlocked(): List<CollisionEventIntakeRecord> {
        if (!file.exists()) return emptyList()
        val bytes = file.inputStream().use { input ->
            val out = ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0
            while (total <= maxBytes) { val n = input.read(buf, 0, min(buf.size, maxBytes + 1 - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
            out.toByteArray()
        }
        if (bytes.size > maxBytes) throw IntegrityError("oversized")
        val payload = try { json.decodeFromString(Payload.serializer(), bytes.decodeToString()) } catch (e: Exception) { throw IntegrityError("malformed") }
        if (payload.schemaVersion != SCHEMA_VERSION) throw IntegrityError("unsupportedSchema")
        if (payload.records.size > maxRecords) throw IntegrityError("tooManyRecords")
        if (!payload.records.all { it.isStructurallyValid }) throw IntegrityError("invalidRecord")
        if (payload.records.map { it.id }.toSet().size != payload.records.size) throw IntegrityError("duplicateIdentifier")
        return sorted(payload.records)
    }

    private fun writeUnlocked(records: List<CollisionEventIntakeRecord>) {
        if (records.size > maxRecords || !records.all { it.isStructurallyValid } || records.map { it.id }.toSet().size != records.size) throw IntegrityError("invalidRecord")
        file.parentFile?.mkdirs()
        val data = json.encodeToString(Payload.serializer(), Payload(SCHEMA_VERSION, sorted(records))).encodeToByteArray()
        if (data.size > maxBytes) throw IntegrityError("oversized")
        val tmp = File(file.parentFile, "${file.name}.tmp"); tmp.writeBytes(data)
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException("rename") }
    }

    private fun <T> locked(op: () -> T): T = synchronized(LOCK) {
        try { op().also { available = true } } catch (e: Exception) { available = false; throw e }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val TERMINAL_RETENTION_MS = 30L * 24 * 3_600_000
        private val LOCK = Any()
        private fun sorted(r: List<CollisionEventIntakeRecord>) = r.sortedWith(compareBy({ it.evidence.receivedAtMs }, { it.id }))
    }
}

sealed interface CollisionEventCoordinatorState {
    data object Idle : CollisionEventCoordinatorState
    data class Pending(val record: CollisionEventIntakeRecord) : CollisionEventCoordinatorState
    data class Terminal(val record: CollisionEventIntakeRecord) : CollisionEventCoordinatorState
    data object InvalidEvent : CollisionEventCoordinatorState
    data object StorageUnavailable : CollisionEventCoordinatorState
}

/** Orchestrateur local : toute transition est écrite avant d'être publiée. */
class CollisionEventCoordinator(private val journal: CollisionEventJournaling, private val clock: () -> Long = System::currentTimeMillis,
                                private val allowSimulated: Boolean = BuildConfig.DEBUG) {
    var state: CollisionEventCoordinatorState = CollisionEventCoordinatorState.Idle; private set
    var onStateChange: ((CollisionEventCoordinatorState) -> Unit)? = null

    fun restore() {
        try {
            val now = clock()
            val records = journal.expireDue(now)
            var candidate = records.lastOrNull { !it.phase.isTerminal }
                ?: return publish(records.lastOrNull()?.let { CollisionEventCoordinatorState.Terminal(it) } ?: CollisionEventCoordinatorState.Idle)
            if (candidate.phase == CollisionEventIntakePhase.RECEIVED) candidate = journal.beginUserDecision(candidate.id, now)
            publish(CollisionEventCoordinatorState.Pending(candidate))
        } catch (e: Exception) { publish(CollisionEventCoordinatorState.StorageUnavailable) }
    }

    fun receive(evidence: CollisionEventEvidence) {
        if (!evidence.isStructurallyValid || (!allowSimulated && evidence.source != CollisionEventSource.SAFETY_KIT)) return publish(CollisionEventCoordinatorState.InvalidEvent)
        val age = evidence.receivedAtMs - evidence.sourceEventDateMs
        if (age < -MAX_FUTURE_CLOCK_SKEW_MS) return publish(CollisionEventCoordinatorState.InvalidEvent)
        try {
            val deadline = if (age > MAX_FRESH_EVENT_AGE_MS) evidence.receivedAtMs else evidence.receivedAtMs + CollisionEventIntakeRecord.MAX_DECISION_WINDOW_MS
            var stored = journal.ingest(CollisionEventIntakeRecord.create(evidence, deadline), evidence.receivedAtMs)
            if (stored.phase.isTerminal) return publish(CollisionEventCoordinatorState.Terminal(stored))
            if (stored.decisionDeadlineMs <= evidence.receivedAtMs) return publish(CollisionEventCoordinatorState.Terminal(journal.expire(stored.id, evidence.receivedAtMs)))
            if (stored.phase == CollisionEventIntakePhase.RECEIVED) stored = journal.beginUserDecision(stored.id, evidence.receivedAtMs)
            publish(CollisionEventCoordinatorState.Pending(stored))
        } catch (e: Exception) { publish(CollisionEventCoordinatorState.StorageUnavailable) }
    }

    fun cancelCurrent(atMs: Long? = null) = decide(atMs) { id, at -> journal.cancel(id, at) }
    fun requestHelpForCurrent(atMs: Long? = null) = decide(atMs) { id, at -> journal.requestHelp(id, at) }
    fun refresh() = restore()

    private fun decide(atMs: Long?, op: (String, Long) -> CollisionEventIntakeRecord) {
        val current = (state as? CollisionEventCoordinatorState.Pending)?.record ?: return
        val at = atMs ?: clock()
        try { publish(CollisionEventCoordinatorState.Terminal(op(current.id, at))) }
        catch (e: CollisionEventIntakeTransitionError) {
            if (e.reason == CollisionEventIntakeTransitionError.Reason.DECISION_WINDOW_CLOSED) expireLate(current.id, at) else publish(CollisionEventCoordinatorState.StorageUnavailable)
        } catch (e: Exception) { publish(CollisionEventCoordinatorState.StorageUnavailable) }
    }

    private fun expireLate(id: String, at: Long) {
        try { publish(CollisionEventCoordinatorState.Terminal(journal.expire(id, at))) } catch (e: Exception) { publish(CollisionEventCoordinatorState.StorageUnavailable) }
    }

    private fun publish(s: CollisionEventCoordinatorState) { state = s; onStateChange?.invoke(s) }

    companion object {
        const val MAX_FRESH_EVENT_AGE_MS = 5 * 60_000L
        const val MAX_FUTURE_CLOCK_SKEW_MS = 5 * 60_000L
    }
}
