package com.yamstack.viim.diagnostics

import android.os.SystemClock
import com.yamstack.viim.safety.LocationReadiness
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

/** Portage de `CollectionHealth.swift`. Aucun événement ne contient de position, vitesse, identifiant de trajet ni contact. */
enum class CollectionHealthEventKind { TRACKING_READY, TRACKING_NOT_READY, PASSIVE_WAKEUP_RECEIVED, MOTION_MOVEMENT_DETECTED, LOCATION_BATCH_RECEIVED, ACCEPTED_SAMPLE, TRIP_STARTED, TRIP_OUTCOME, PERSISTENCE_FAILURE }
enum class CollectionHealthTripOutcome { PERSISTED, REJECTED, RECOVERED, FAILED_RETRYABLE }

/** Codes fermés uniquement : un message libre pourrait faire entrer une donnée utilisateur dans le journal. */
enum class CollectionHealthPersistenceFailure { HEALTH_JOURNAL_READ, HEALTH_JOURNAL_WRITE, ACTIVE_TRIP_JOURNAL_READ, ACTIVE_TRIP_JOURNAL_WRITE, TRIP_STORE_READ, TRIP_STORE_WRITE, UNKNOWN }

/** Horloges injectables : murale (ms) et monotone depuis le démarrage (ms, `elapsedRealtime`). */
interface HealthClock { fun nowMs(): Long; fun uptimeMs(): Long }
object SystemHealthClock : HealthClock {
    override fun nowMs() = System.currentTimeMillis()
    override fun uptimeMs() = SystemClock.elapsedRealtime()
}

@Serializable
data class CollectionHealthEvent(
    val id: String = UUID.randomUUID().toString(),
    val occurredAtMs: Long,
    val evidenceAtMs: Long? = null,
    val systemUptimeMs: Long,
    val bootAnchorMs: Long = occurredAtMs - systemUptimeMs,
    val kind: CollectionHealthEventKind,
    val tripOutcome: CollectionHealthTripOutcome? = null,
    val persistenceFailure: CollectionHealthPersistenceFailure? = null,
    val version: Int = SCHEMA_VERSION
) {
    val isStructurallyValid: Boolean get() {
        if (version != SCHEMA_VERSION || systemUptimeMs < 0) return false
        return when (kind) {
            CollectionHealthEventKind.TRIP_OUTCOME -> tripOutcome != null && persistenceFailure == null
            CollectionHealthEventKind.PERSISTENCE_FAILURE -> persistenceFailure != null && tripOutcome == null
            else -> tripOutcome == null && persistenceFailure == null
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        fun of(kind: CollectionHealthEventKind, atMs: Long, uptimeMs: Long) = CollectionHealthEvent(occurredAtMs = atMs, systemUptimeMs = uptimeMs, kind = kind)
        fun outcome(o: CollectionHealthTripOutcome, atMs: Long, uptimeMs: Long, evidenceAtMs: Long? = null) =
            CollectionHealthEvent(occurredAtMs = atMs, evidenceAtMs = evidenceAtMs, systemUptimeMs = uptimeMs, kind = CollectionHealthEventKind.TRIP_OUTCOME, tripOutcome = o)
        fun failure(f: CollectionHealthPersistenceFailure, atMs: Long, uptimeMs: Long) =
            CollectionHealthEvent(occurredAtMs = atMs, systemUptimeMs = uptimeMs, kind = CollectionHealthEventKind.PERSISTENCE_FAILURE, persistenceFailure = f)
    }
}

interface CollectionHealthJournaling {
    val storageAvailable: Boolean
    fun load(nowMs: Long): List<CollectionHealthEvent>
    fun append(event: CollectionHealthEvent, nowMs: Long)
}

/** Portage de `CollectionHealthJournal` : fichier JSON borné, rétention 7 jours, fichier corrompu mis en quarantaine. */
class CollectionHealthJournal(
    private val file: File,
    maximumEventCount: Int = DEFAULT_MAX_EVENTS,
    maximumFileBytes: Int = DEFAULT_MAX_BYTES
) : CollectionHealthJournaling {
    sealed class IntegrityError(m: String) : Exception(m) {
        class Oversized : IntegrityError("oversized"); class Malformed : IntegrityError("malformed"); class InvalidEvent : IntegrityError("invalidEvent")
        class DuplicateIdentifier : IntegrityError("duplicateIdentifier"); class TooManyEvents : IntegrityError("tooManyEvents")
    }

    private val maxEvents = max(1, maximumEventCount)
    private val maxBytes = max(1, maximumFileBytes)
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val serializer = ListSerializer(CollectionHealthEvent.serializer())
    @Volatile private var available = true
    private val _changes = MutableStateFlow(0L)
    /** Équivalent de `viimCollectionHealthDidChange`. */
    val changes: StateFlow<Long> = _changes

    override val storageAvailable get() = synchronized(LOCK) { available }

    override fun load(nowMs: Long): List<CollectionHealthEvent> = synchronized(LOCK) {
        try {
            val stored = loadUnlocked()
            val retained = retained(stored, nowMs)
            if (retained != stored) { writeUnlocked(retained); available = true }
            retained
        } catch (e: IntegrityError) {
            runCatching { quarantineUnlocked() }
            available = false; throw e
        } catch (e: Exception) { available = false; throw e }
    }

    override fun append(event: CollectionHealthEvent, nowMs: Long) {
        if (!event.isStructurallyValid) throw IntegrityError.InvalidEvent()
        synchronized(LOCK) {
            try {
                var events = try { loadUnlocked() } catch (e: IntegrityError) {
                    quarantineUnlocked()
                    ViimDiagnostics.log("collection.health.journal.recovered reason=${e.message} quarantine=true")
                    listOf(CollectionHealthEvent.failure(CollectionHealthPersistenceFailure.HEALTH_JOURNAL_READ, nowMs, event.systemUptimeMs))
                }
                events = retained(events, nowMs)
                if (events.any { it.id == event.id } || shouldCoalesce(event, events)) return
                writeUnlocked(retained(events + event, nowMs))
                available = true
            } catch (e: Exception) { available = false; _changes.value++; throw e }
        }
        _changes.value++
    }

    private fun loadUnlocked(): List<CollectionHealthEvent> {
        if (!file.exists()) return emptyList()
        val bytes = file.inputStream().use { input ->
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0
            while (total <= maxBytes) { val n = input.read(buf, 0, minOf(buf.size, maxBytes + 1 - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
            out.toByteArray()
        }
        if (bytes.size > maxBytes) throw IntegrityError.Oversized()
        val events = try { json.decodeFromString(serializer, bytes.decodeToString()) } catch (e: Exception) { throw IntegrityError.Malformed() }
        if (events.size > maxEvents) throw IntegrityError.TooManyEvents()
        if (!events.all { it.isStructurallyValid }) throw IntegrityError.InvalidEvent()
        if (events.map { it.id }.toSet().size != events.size) throw IntegrityError.DuplicateIdentifier()
        return events.sortedWith(ORDER)
    }

    private fun retained(events: List<CollectionHealthEvent>, nowMs: Long): List<CollectionHealthEvent> {
        val cutoff = nowMs - RETENTION_MS
        val recent = events.filter { it.occurredAtMs >= cutoff }.sortedWith(ORDER)
        // Deux ancres non sensibles survivent à la fenêtre pour qu'une longue absence
        // ne devienne pas une « première observation ».
        val older = events.filter { it.occurredAtMs < cutoff }
        val anchors = listOfNotNull(
            older.firstOrNull { it.kind == CollectionHealthEventKind.TRACKING_READY },
            older.lastOrNull { it.kind == CollectionHealthEventKind.ACCEPTED_SAMPLE || (it.kind == CollectionHealthEventKind.TRIP_OUTCOME && it.tripOutcome == CollectionHealthTripOutcome.PERSISTED) }
        ).distinctBy { it.id }
        return (anchors + recent.takeLast(max(0, maxEvents - anchors.size))).sortedWith(ORDER)
    }

    private fun shouldCoalesce(e: CollectionHealthEvent, events: List<CollectionHealthEvent>): Boolean {
        if (e.kind !in COALESCED) return false
        val latest = events.lastOrNull { it.kind == e.kind } ?: return false
        val elapsed = e.occurredAtMs - latest.occurredAtMs
        return elapsed in 0 until HEARTBEAT_COALESCING_MS
    }

    private fun writeUnlocked(events: List<CollectionHealthEvent>) {
        file.parentFile?.mkdirs()
        val data = json.encodeToString(serializer, events).encodeToByteArray()
        if (data.size > maxBytes) throw IntegrityError.Oversized()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw java.io.IOException("rename") }
    }

    private fun quarantineUnlocked() {
        if (!file.exists()) return
        val target = File(file.parentFile, "${file.nameWithoutExtension}.corrupt-${UUID.randomUUID()}.json")
        if (!file.renameTo(target)) throw java.io.IOException("quarantine")
    }

    companion object {
        const val RETENTION_MS = 7 * 24 * 3_600_000L
        const val HEARTBEAT_COALESCING_MS = 5 * 60_000L
        const val DEFAULT_MAX_EVENTS = 512
        const val DEFAULT_MAX_BYTES = 256_000
        private val LOCK = Any()
        private val COALESCED = setOf(CollectionHealthEventKind.LOCATION_BATCH_RECEIVED, CollectionHealthEventKind.ACCEPTED_SAMPLE, CollectionHealthEventKind.MOTION_MOVEMENT_DETECTED)
        internal val ORDER = compareBy<CollectionHealthEvent>({ it.occurredAtMs }, { it.id })
    }
}

/** Enregistreur tolérant : une panne du journal de santé ne doit jamais casser la collecte. */
class CollectionHealthRecorder(val journal: CollectionHealthJournaling, private val clock: HealthClock = SystemHealthClock) {
    fun record(kind: CollectionHealthEventKind, atMs: Long = clock.nowMs()) = safe(kind.name) { CollectionHealthEvent.of(kind, atMs, clock.uptimeMs()) }
    fun outcome(o: CollectionHealthTripOutcome, atMs: Long = clock.nowMs(), evidenceAtMs: Long? = null) = safe(o.name) { CollectionHealthEvent.outcome(o, atMs, clock.uptimeMs(), evidenceAtMs) }
    fun failure(f: CollectionHealthPersistenceFailure, atMs: Long = clock.nowMs()) = safe(f.name) { CollectionHealthEvent.failure(f, atMs, clock.uptimeMs()) }
    fun snapshot(readiness: LocationReadiness, hasStaleActiveDraft: Boolean): CollectionHealthSnapshot {
        val now = clock.nowMs()
        return try {
            CollectionHealthSnapshot.evaluate(journal.load(now), readiness, journal.storageAvailable, hasStaleActiveDraft, now, clock.uptimeMs())
        } catch (e: Exception) {
            ViimDiagnostics.log("collection.health.load.failed")
            runCatching { journal.append(CollectionHealthEvent.failure(CollectionHealthPersistenceFailure.HEALTH_JOURNAL_READ, now, clock.uptimeMs()), now) }
            CollectionHealthSnapshot.evaluate(emptyList(), readiness, false, hasStaleActiveDraft, now, clock.uptimeMs())
        }
    }
    private inline fun safe(label: String, make: () -> CollectionHealthEvent) {
        val e = make()
        try { journal.append(e, clock.nowMs()) } catch (x: Exception) { ViimDiagnostics.log("collection.health.append.failed kind=$label") }
    }
}

enum class CollectionHealthPersistenceRisk { FAILED_RETRYABLE, STALE_ACTIVE_DRAFT, PERSISTENCE_FAILURE }

sealed interface CollectionHealthState {
    data object Unavailable : CollectionHealthState
    data class ConfigurationRequired(val readiness: LocationReadiness) : CollectionHealthState
    data class PersistenceAtRisk(val risk: CollectionHealthPersistenceRisk) : CollectionHealthState
    data class ProbableDataLoss(val movementDetectedAtMs: Long) : CollectionHealthState
    data class ReceivingFreshSamples(val lastAcceptedSampleAtMs: Long) : CollectionHealthState
    data class RecentlyObserved(val lastEvidenceAtMs: Long) : CollectionHealthState
    data class ClockUntrusted(val lastEvidenceAtMs: Long?) : CollectionHealthState
    data class NoRecentEvidence(val lastEvidenceAtMs: Long?) : CollectionHealthState
    data object AwaitingFirstEvidence : CollectionHealthState

    val diagnosticValue: String get() = when (this) {
        Unavailable -> "unavailable"
        is ConfigurationRequired -> "configurationRequired:${readiness.name}"
        is PersistenceAtRisk -> "persistenceAtRisk:${risk.name}"
        is ProbableDataLoss -> "probableDataLoss"
        is ReceivingFreshSamples -> "receivingFreshSamples"
        is RecentlyObserved -> "recentlyObserved"
        is ClockUntrusted -> "clockUntrusted"
        is NoRecentEvidence -> "noRecentEvidence"
        AwaitingFirstEvidence -> "awaitingFirstEvidence"
    }
}

data class CollectionHealthWindowSummary(
    val passiveWakeupCount: Int = 0, val locationBatchCount: Int = 0, val acceptedSampleHeartbeatCount: Int = 0, val tripStartedCount: Int = 0,
    val persistedTripCount: Int = 0, val rejectedTripCount: Int = 0, val recoveredTripCount: Int = 0, val failedRetryableTripCount: Int = 0,
    val persistenceFailureCount: Int = 0
)

data class CollectionHealthSnapshot(
    val state: CollectionHealthState,
    val lastPassiveWakeupAtMs: Long? = null,
    val lastMovementDetectedAtMs: Long? = null,
    val lastLocationBatchAtMs: Long? = null,
    val lastAcceptedSampleAtMs: Long? = null,
    val lastSuccessfulTripAtMs: Long? = null,
    val summary: CollectionHealthWindowSummary = CollectionHealthWindowSummary(),
    /** Blocage de réglage système + conduite récurrente prouvée (≥ 2 jours distincts sur 7) : bannière bloquante. */
    val isBackgroundCaptureStalled: Boolean = false
) {
    companion object {
        const val MOVEMENT_SAMPLE_DEADLINE_MS = 5 * 60_000L
        const val FRESH_SAMPLE_INTERVAL_MS = 24 * 3_600_000L
        const val RECENT_EVIDENCE_INTERVAL_MS = 7 * 24 * 3_600_000L
        const val CLOCK_DIVERGENCE_TOLERANCE_MS = 5_000L
        val UNAVAILABLE = CollectionHealthSnapshot(CollectionHealthState.Unavailable)

        private fun isEvidence(e: CollectionHealthEvent) = e.kind == CollectionHealthEventKind.ACCEPTED_SAMPLE ||
            (e.kind == CollectionHealthEventKind.TRIP_OUTCOME && e.tripOutcome == CollectionHealthTripOutcome.PERSISTED)

        fun evaluate(events: List<CollectionHealthEvent>, readiness: LocationReadiness, storageAvailable: Boolean, hasStaleActiveDraft: Boolean,
                     nowMs: Long, systemUptimeMs: Long, bootAnchorMs: Long = nowMs - systemUptimeMs): CollectionHealthSnapshot {
            val windowStart = nowMs - RECENT_EVIDENCE_INTERVAL_MS
            val r = events.filter { it.isStructurallyValid && it.occurredAtMs in windowStart..nowMs }.sortedWith(CollectionHealthJournal.ORDER)
            fun latest(k: CollectionHealthEventKind) = r.lastOrNull { it.kind == k }?.occurredAtMs
            fun age(e: CollectionHealthEvent) = reliableAge(e, nowMs, systemUptimeMs, bootAnchorMs)
            val lastSample = latest(CollectionHealthEventKind.ACCEPTED_SAMPLE)
            val lastTrip = r.lastOrNull { it.kind == CollectionHealthEventKind.TRIP_OUTCOME && it.tripOutcome == CollectionHealthTripOutcome.PERSISTED }?.let { it.evidenceAtMs ?: it.occurredAtMs }
            val observingSince = events.filter { it.isStructurallyValid && it.kind == CollectionHealthEventKind.TRACKING_READY && it.occurredAtMs <= nowMs }.minOfOrNull { it.occurredAtMs }

            val sampleEvent = r.lastOrNull { it.kind == CollectionHealthEventKind.ACCEPTED_SAMPLE }
            val liveEvidence = r.lastOrNull(::isEvidence)
            val state: CollectionHealthState = when {
                !storageAvailable -> CollectionHealthState.Unavailable
                readiness != LocationReadiness.READY -> CollectionHealthState.ConfigurationRequired(readiness)
                hasStaleActiveDraft -> CollectionHealthState.PersistenceAtRisk(CollectionHealthPersistenceRisk.STALE_ACTIVE_DRAFT)
                hasUnresolvedRetryable(r) -> CollectionHealthState.PersistenceAtRisk(CollectionHealthPersistenceRisk.FAILED_RETRYABLE)
                // Un échantillon GPS ultérieur ne prouve pas que le stockage écrit de nouveau.
                r.any { it.kind == CollectionHealthEventKind.PERSISTENCE_FAILURE } -> CollectionHealthState.PersistenceAtRisk(CollectionHealthPersistenceRisk.PERSISTENCE_FAILURE)
                else -> {
                    val movement = r.firstOrNull { m ->
                        m.kind == CollectionHealthEventKind.MOTION_MOVEMENT_DETECTED && (age(m)?.let { it >= MOVEMENT_SAMPLE_DEADLINE_MS } == true) &&
                            r.none { it.kind == CollectionHealthEventKind.ACCEPTED_SAMPLE && it.systemUptimeMs >= m.systemUptimeMs && age(it) != null }
                    }
                    val sampleAge = sampleEvent?.let(::age)
                    val recentEvidence = listOfNotNull(lastSample, lastTrip).maxOrNull()
                    val historical = events.filter(::isEvidence).map { it.evidenceAtMs ?: it.occurredAtMs }.filter { it <= nowMs }.maxOrNull()
                    when {
                        movement != null -> CollectionHealthState.ProbableDataLoss(movement.occurredAtMs)
                        sampleEvent != null && sampleAge != null && sampleAge < FRESH_SAMPLE_INTERVAL_MS -> CollectionHealthState.ReceivingFreshSamples(sampleEvent.occurredAtMs)
                        liveEvidence != null && age(liveEvidence) == null -> CollectionHealthState.ClockUntrusted(liveEvidence.occurredAtMs)
                        recentEvidence != null && nowMs - recentEvidence < RECENT_EVIDENCE_INTERVAL_MS -> CollectionHealthState.RecentlyObserved(recentEvidence)
                        historical != null -> CollectionHealthState.NoRecentEvidence(historical)
                        observingSince != null && nowMs - observingSince >= FRESH_SAMPLE_INTERVAL_MS -> CollectionHealthState.NoRecentEvidence(null)
                        else -> CollectionHealthState.AwaitingFirstEvidence
                    }
                }
            }
            return CollectionHealthSnapshot(state, latest(CollectionHealthEventKind.PASSIVE_WAKEUP_RECEIVED), latest(CollectionHealthEventKind.MOTION_MOVEMENT_DETECTED),
                latest(CollectionHealthEventKind.LOCATION_BATCH_RECEIVED), lastSample, lastTrip, summarize(r),
                storageAvailable && detectBackgroundCaptureStall(readiness, r, nowMs))
        }

        /** Deux jours calendaires UTC distincts avec mouvement ou démarrage de trajet ; jamais pour READY, NOT_DETERMINED ou PASSIVE_WAKEUP_PENDING. */
        fun detectBackgroundCaptureStall(readiness: LocationReadiness, events: List<CollectionHealthEvent>, nowMs: Long): Boolean {
            if (readiness in setOf(LocationReadiness.READY, LocationReadiness.PERMISSION_NOT_DETERMINED, LocationReadiness.PASSIVE_WAKEUP_PENDING)) return false
            val start = nowMs - RECENT_EVIDENCE_INTERVAL_MS
            return events.filter { it.isStructurallyValid && (it.kind == CollectionHealthEventKind.MOTION_MOVEMENT_DETECTED || it.kind == CollectionHealthEventKind.TRIP_STARTED) && it.occurredAtMs in start..nowMs }
                .map { Instant.ofEpochMilli(it.occurredAtMs).atZone(ZoneOffset.UTC).toLocalDate() }.toSet().size >= 2
        }

        /** Âge le plus pessimiste entre horloge murale et monotone ; null si date future ou divergence. */
        private fun reliableAge(e: CollectionHealthEvent, nowMs: Long, uptimeMs: Long, bootAnchorMs: Long): Long? {
            val wall = nowMs - e.occurredAtMs; val up = uptimeMs - e.systemUptimeMs
            if (wall < 0 || up < 0 || abs(e.bootAnchorMs - bootAnchorMs) > CLOCK_DIVERGENCE_TOLERANCE_MS || abs(wall - up) > CLOCK_DIVERGENCE_TOLERANCE_MS) return null
            return max(wall, up)
        }

        private fun hasUnresolvedRetryable(r: List<CollectionHealthEvent>): Boolean {
            val f = r.lastOrNull { it.kind == CollectionHealthEventKind.TRIP_OUTCOME && it.tripOutcome == CollectionHealthTripOutcome.FAILED_RETRYABLE } ?: return false
            return r.none { it.occurredAtMs > f.occurredAtMs && it.kind == CollectionHealthEventKind.TRIP_OUTCOME &&
                (it.tripOutcome == CollectionHealthTripOutcome.PERSISTED || it.tripOutcome == CollectionHealthTripOutcome.RECOVERED) }
        }

        private fun summarize(r: List<CollectionHealthEvent>): CollectionHealthWindowSummary {
            fun k(kind: CollectionHealthEventKind) = r.count { it.kind == kind }
            fun o(out: CollectionHealthTripOutcome) = r.count { it.kind == CollectionHealthEventKind.TRIP_OUTCOME && it.tripOutcome == out }
            return CollectionHealthWindowSummary(k(CollectionHealthEventKind.PASSIVE_WAKEUP_RECEIVED), k(CollectionHealthEventKind.LOCATION_BATCH_RECEIVED),
                k(CollectionHealthEventKind.ACCEPTED_SAMPLE), k(CollectionHealthEventKind.TRIP_STARTED), o(CollectionHealthTripOutcome.PERSISTED),
                o(CollectionHealthTripOutcome.REJECTED), o(CollectionHealthTripOutcome.RECOVERED), o(CollectionHealthTripOutcome.FAILED_RETRYABLE),
                k(CollectionHealthEventKind.PERSISTENCE_FAILURE))
        }
    }
}
