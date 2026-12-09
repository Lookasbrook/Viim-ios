package com.yamstack.viim.safety

import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.diagnostics.ViimDiagnostics
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Portage de `CollisionDetection.swift`. Mode observation seulement : aucune alerte, aucun
 * envoi réseau, aucune coordonnée persistée. La protection collision reste indisponible.
 */

enum class CollisionActivationBlocker { SERVER_KILL_SWITCH_DISABLED, SAFETY_KIT_ENTITLEMENT_MISSING, NOTIFICATION_PERMISSION_MISSING, EMERGENCY_CONSENT_MISSING, PROVIDER_DELIVERY_UNVERIFIED }

/** Toutes les portes restent fermées tant que la chaîne complète n'a pas été prouvée de bout en bout. */
data class CollisionActivationPrerequisites(
    val serverKillSwitchEnabled: Boolean, val hasSafetyKitEntitlement: Boolean, val hasNotificationPermission: Boolean,
    val hasEmergencyConsent: Boolean, val isProviderDeliveryVerified: Boolean
) {
    val blockers: List<CollisionActivationBlocker> get() = buildList {
        if (!serverKillSwitchEnabled) add(CollisionActivationBlocker.SERVER_KILL_SWITCH_DISABLED)
        if (!hasSafetyKitEntitlement) add(CollisionActivationBlocker.SAFETY_KIT_ENTITLEMENT_MISSING)
        if (!hasNotificationPermission) add(CollisionActivationBlocker.NOTIFICATION_PERMISSION_MISSING)
        if (!hasEmergencyConsent) add(CollisionActivationBlocker.EMERGENCY_CONSENT_MISSING)
        if (!isProviderDeliveryVerified) add(CollisionActivationBlocker.PROVIDER_DELIVERY_UNVERIFIED)
    }
    val canActivate get() = blockers.isEmpty()
    companion object { val SAFE_DEFAULT = CollisionActivationPrerequisites(false, false, false, false, false) }
}

/** Contrat réseau futur : la position est optionnelle et ne bloque jamais création ou annulation. */
@Serializable
data class CollisionEscalationEnvelope(
    val eventID: String, val detectedAtMs: Long, val confirmationDeadlineMs: Long, val latitude: Double? = null, val longitude: Double? = null,
    val consentVersion: String, val schemaVersion: Int = SCHEMA_VERSION
) {
    val idempotencyKey get() = "viim-collision-${eventID.lowercase()}"
    val isStructurallyValid: Boolean get() {
        val bothAbsent = latitude == null && longitude == null
        val bothValid = latitude != null && longitude != null && latitude in -90.0..90.0 && longitude in -180.0..180.0
        return schemaVersion == SCHEMA_VERSION && confirmationDeadlineMs > detectedAtMs && confirmationDeadlineMs - detectedAtMs <= 5 * 60_000 &&
            consentVersion.isNotBlank() && (bothAbsent || bothValid)
    }
    companion object { const val SCHEMA_VERSION = 1 }
}

enum class CollisionEscalationPhase { AWAITING_CONFIRMATION, CANCELLED, READY_FOR_DELIVERY, PROVIDER_ACCEPTED, DELIVERED, FAILED_RETRYABLE }

class CollisionEscalationTransitionError(val reason: Reason) : Exception(reason.name) {
    enum class Reason { INVALID_ENVELOPE, CONFIRMATION_WINDOW_OPEN, CANCELLATION_WINDOW_CLOSED, INVALID_TRANSITION, INVALID_PROVIDER_RECEIPT }
}

class CollisionEscalationRecord(val envelope: CollisionEscalationEnvelope) {
    var phase = CollisionEscalationPhase.AWAITING_CONFIRMATION; private set
    var updatedAtMs = envelope.detectedAtMs; private set
    var providerMessageID: String? = null; private set
    init { if (!envelope.isStructurallyValid) fail(CollisionEscalationTransitionError.Reason.INVALID_ENVELOPE) }
    private fun fail(r: CollisionEscalationTransitionError.Reason): Nothing = throw CollisionEscalationTransitionError(r)

    fun cancel(atMs: Long) {
        if (phase != CollisionEscalationPhase.AWAITING_CONFIRMATION) fail(CollisionEscalationTransitionError.Reason.INVALID_TRANSITION)
        if (atMs > envelope.confirmationDeadlineMs) fail(CollisionEscalationTransitionError.Reason.CANCELLATION_WINDOW_CLOSED)
        phase = CollisionEscalationPhase.CANCELLED; updatedAtMs = atMs
    }
    fun releaseForDelivery(atMs: Long) {
        if (phase == CollisionEscalationPhase.READY_FOR_DELIVERY) return
        if (phase != CollisionEscalationPhase.AWAITING_CONFIRMATION) fail(CollisionEscalationTransitionError.Reason.INVALID_TRANSITION)
        if (atMs < envelope.confirmationDeadlineMs) fail(CollisionEscalationTransitionError.Reason.CONFIRMATION_WINDOW_OPEN)
        phase = CollisionEscalationPhase.READY_FOR_DELIVERY; updatedAtMs = atMs
    }
    fun markProviderAccepted(messageID: String, atMs: Long) {
        val clean = messageID.trim()
        if (clean.isEmpty()) fail(CollisionEscalationTransitionError.Reason.INVALID_PROVIDER_RECEIPT)
        if (phase == CollisionEscalationPhase.PROVIDER_ACCEPTED && providerMessageID == clean) return
        if (phase != CollisionEscalationPhase.READY_FOR_DELIVERY && phase != CollisionEscalationPhase.FAILED_RETRYABLE) fail(CollisionEscalationTransitionError.Reason.INVALID_TRANSITION)
        phase = CollisionEscalationPhase.PROVIDER_ACCEPTED; providerMessageID = clean; updatedAtMs = atMs
    }
    fun markDelivered(atMs: Long) {
        if (phase == CollisionEscalationPhase.DELIVERED) return
        if (phase != CollisionEscalationPhase.PROVIDER_ACCEPTED || providerMessageID == null) fail(CollisionEscalationTransitionError.Reason.INVALID_TRANSITION)
        phase = CollisionEscalationPhase.DELIVERED; updatedAtMs = atMs
    }
    fun markRetryableFailure(atMs: Long) {
        if (phase != CollisionEscalationPhase.READY_FOR_DELIVERY && phase != CollisionEscalationPhase.PROVIDER_ACCEPTED) fail(CollisionEscalationTransitionError.Reason.INVALID_TRANSITION)
        phase = CollisionEscalationPhase.FAILED_RETRYABLE; updatedAtMs = atMs
    }
}

/** Échantillon minimal : aucune coordonnée, aucune trace haute fréquence persistée. Horodatages en ms. */
data class CollisionSensorFrame(
    val timestampMs: Long, val userAccelerationMagnitudeG: Double, val rotationRateMagnitude: Double,
    val gpsSpeedKmh: Double?, val gpsSpeedAccuracyKmh: Double?, val gpsTimestampMs: Long?,
    val userAccelX: Double? = null, val userAccelY: Double? = null, val userAccelZ: Double? = null,
    val gravityX: Double? = null, val gravityY: Double? = null, val gravityZ: Double? = null,
    val gyroX: Double? = null, val gyroY: Double? = null, val gyroZ: Double? = null
)

enum class CollisionShadowReviewLabel { NO_UNUSUAL_EVENT, HARD_BRAKING, ROAD_IMPACT, PHONE_MOVEMENT, REAL_COLLISION, UNCERTAIN }

@Serializable
data class CollisionShadowCandidate(
    val id: String, val algorithmVersion: String, val impactAtMs: Long, val confirmedAtMs: Long,
    val peakUserAccelerationG: Double, val peakRotationRate: Double, val preImpactSpeedKmh: Double, val postImpactSpeedKmh: Double,
    val speedLossKmh: Double, val preImpactSpeedAccuracyKmh: Double? = null, val postImpactSpeedAccuracyKmh: Double? = null,
    val tripID: String? = null, val vehicleType: VehicleType? = null,
    val predictedProbability: Double? = null, val severityTier: String? = null,
    val gpsDropoutPost: Boolean? = null, val gravityTiltChangeDeg: Double? = null
) {
    /** Validation large : rejette seulement l'impossible ; les seuils restent dans la politique. */
    val isStructurallyValid: Boolean get() {
        val delay = confirmedAtMs - impactAtMs
        fun acc(v: Double?) = v == null || (v.isFinite() && v in 0.0..100.0)
        return algorithmVersion.isNotEmpty() && algorithmVersion.encodeToByteArray().size <= 128 && delay in 0..60_000 &&
            peakUserAccelerationG.isFinite() && peakUserAccelerationG in 0.0..100.0 && peakRotationRate.isFinite() && peakRotationRate in 0.0..1000.0 &&
            preImpactSpeedKmh.isFinite() && preImpactSpeedKmh in 0.0..600.0 && postImpactSpeedKmh.isFinite() && postImpactSpeedKmh in 0.0..600.0 &&
            speedLossKmh.isFinite() && speedLossKmh in 0.0..600.0 && postImpactSpeedKmh <= preImpactSpeedKmh &&
            abs(preImpactSpeedKmh - postImpactSpeedKmh - speedLossKmh) <= 0.1 && acc(preImpactSpeedAccuracyKmh) && acc(postImpactSpeedAccuracyKmh)
    }
    fun contextualized(tripID: String, vehicleType: VehicleType) = copy(tripID = tripID, vehicleType = vehicleType)
}

/** Un téléphone peut bouger dans l'habitacle : pic plus fort ET perte de vitesse GPS fiable exigés. */
data class CollisionDetectionPolicy(
    val minimumImpactG: Double, val minimumPreImpactSpeedKmh: Double, val minimumSpeedLossKmh: Double, val maximumGPSSpeedAccuracyKmh: Double,
    val maximumGPSAgeMs: Long, val confirmationWindowMs: Long, val candidateCooldownMs: Long
) {
    fun qualifiedSpeed(f: CollisionSensorFrame): Pair<Double, Double>? {
        val speed = f.gpsSpeedKmh ?: return null; val accuracy = f.gpsSpeedAccuracyKmh ?: return null; val ts = f.gpsTimestampMs ?: return null
        if (!speed.isFinite() || speed < 0 || !accuracy.isFinite() || accuracy < 0 || accuracy > maximumGPSSpeedAccuracyKmh) return null
        val age = f.timestampMs - ts
        return if (age >= -500 && age <= maximumGPSAgeMs) speed to accuracy else null
    }
    companion object { val SHADOW_V2 = CollisionDetectionPolicy(3.5, 20.0, 12.0, 9.0, 3_000, 5_000, 60_000) }
}

class CollisionDetectionEngine(private val policy: CollisionDetectionPolicy = CollisionDetectionPolicy.SHADOW_V2, private val idFactory: () -> String = { UUID.randomUUID().toString() }) {
    private class Pending(val impactAtMs: Long, val preSpeed: Double, val preAccuracy: Double, var peakG: Double, var peakRotation: Double)
    private var pending: Pending? = null
    private var lastCandidateAtMs: Long? = null
    private var lastFrameAtMs: Long? = null
    val hasPendingImpact get() = pending != null

    fun reset() { pending = null; lastFrameAtMs = null }

    fun ingest(f: CollisionSensorFrame): CollisionShadowCandidate? {
        if (!f.userAccelerationMagnitudeG.isFinite() || f.userAccelerationMagnitudeG < 0 || !f.rotationRateMagnitude.isFinite() || f.rotationRateMagnitude < 0) return null
        // Une discontinuité d'horloge rend la fenêtre de confirmation non fiable.
        lastFrameAtMs?.let { if (f.timestampMs < it) pending = null }
        lastFrameAtMs = f.timestampMs
        lastCandidateAtMs?.let { if (f.timestampMs - it < policy.candidateCooldownMs) { pending = null; return null } }

        pending?.let { p ->
            val elapsed = f.timestampMs - p.impactAtMs
            if (elapsed > policy.confirmationWindowMs) pending = null
            else if (elapsed >= 0) {
                p.peakG = max(p.peakG, f.userAccelerationMagnitudeG); p.peakRotation = max(p.peakRotation, f.rotationRateMagnitude)
                val post = policy.qualifiedSpeed(f)
                val gpsTs = f.gpsTimestampMs
                if (post != null && gpsTs != null && gpsTs > p.impactAtMs) {
                    // Perte confirmée seulement après avoir retranché les deux incertitudes GPS.
                    val conservative = (p.preSpeed - p.preAccuracy) - (post.first + post.second)
                    if (conservative >= policy.minimumSpeedLossKmh) {
                        val c = CollisionShadowCandidate(idFactory(), ALGORITHM_VERSION, p.impactAtMs, f.timestampMs, p.peakG, p.peakRotation,
                            p.preSpeed, post.first, p.preSpeed - post.first, p.preAccuracy, post.second)
                        pending = null; lastCandidateAtMs = f.timestampMs
                        return c
                    }
                }
                return null
            }
        }

        if (f.userAccelerationMagnitudeG < policy.minimumImpactG) return null
        val pre = policy.qualifiedSpeed(f) ?: return null
        if (pre.first < policy.minimumPreImpactSpeedKmh) return null
        pending = Pending(f.timestampMs, pre.first, pre.second, f.userAccelerationMagnitudeG, f.rotationRateMagnitude)
        return null
    }

    companion object { const val ALGORITHM_VERSION = "collision-shadow-v2-impact-gps-uncertainty" }
}

/** Fichier JSON borné partagé par les journaux collision ; un fichier illisible est mis en quarantaine, jamais écrasé. */
internal class BoundedJsonFile<T>(private val file: File, private val maxBytes: Int, private val serializer: KSerializer<List<T>>) {
    class Integrity(val reason: String) : Exception(reason)
    private val json = Json { encodeDefaults = true }

    fun read(validate: (List<T>) -> String?): List<T> {
        if (!file.exists()) return emptyList()
        val bytes = file.inputStream().use { input ->
            val out = ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0
            while (total <= maxBytes) { val n = input.read(buf, 0, min(buf.size, maxBytes + 1 - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
            out.toByteArray()
        }
        if (bytes.size > maxBytes) throw Integrity("oversized")
        val items = try { json.decodeFromString(serializer, bytes.decodeToString()) } catch (e: Exception) { throw Integrity("malformed") }
        validate(items)?.let { throw Integrity(it) }
        return items
    }

    fun write(items: List<T>) {
        file.parentFile?.mkdirs()
        val data = json.encodeToString(serializer, items).encodeToByteArray()
        if (data.size > maxBytes) throw Integrity("oversized")
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException("rename") }
    }

    fun quarantine() {
        if (!file.exists()) return
        if (!file.renameTo(File(file.parentFile, "${file.nameWithoutExtension}.corrupt-${UUID.randomUUID()}.json"))) throw IOException("quarantine")
    }

    /** Lecture tolérante pour une écriture : un journal corrompu est isolé puis repart vide. */
    fun readForWrite(log: String, validate: (List<T>) -> String?): List<T> = try { read(validate) } catch (e: Integrity) {
        quarantine(); ViimDiagnostics.log("$log reason=${e.reason} quarantine=true"); emptyList()
    }
}

class CollisionShadowJournal(file: File, private val retentionLimit: Int = 100, maximumFileBytes: Int = 512_000) {
    private val store = BoundedJsonFile(file, max(1, maximumFileBytes), ListSerializer(CollisionShadowCandidate.serializer()))
    private fun validate(c: List<CollisionShadowCandidate>) = when {
        !c.all { it.isStructurallyValid } -> "invalidEvidence"
        c.map { it.id }.toSet().size != c.size -> "duplicateIdentifier"
        else -> null
    }
    fun load(): List<CollisionShadowCandidate> = synchronized(LOCK) { store.read(::validate) }
    fun append(candidate: CollisionShadowCandidate) = synchronized(LOCK) {
        if (!candidate.isStructurallyValid) throw BoundedJsonFile.Integrity("invalidEvidence")
        val list = store.readForWrite("collision.shadow.journal.recovered", ::validate).toMutableList()
        // Rejouer le même événement après une reprise est idempotent ; un conflit est une erreur.
        list.firstOrNull { it.id == candidate.id }?.let { if (it == candidate) return@synchronized; throw BoundedJsonFile.Integrity("conflictingIdentifier") }
        list.add(candidate)
        store.write(list.takeLast(max(1, retentionLimit)))
    }
    companion object { private val LOCK = Any() }
}

@Serializable
data class CollisionShadowReviewAnnotation(val candidateID: String, val label: CollisionShadowReviewLabel, val reviewedAtMs: Long, val version: Int = SCHEMA_VERSION) {
    val isStructurallyValid get() = version == SCHEMA_VERSION
    companion object { const val SCHEMA_VERSION = 1 }
}

/** Les réponses utilisateur restent séparées de la preuve capteur : corriger une étiquette ne réécrit jamais les candidats. */
class CollisionShadowReviewJournal(file: File, private val retentionLimit: Int = 100, maximumFileBytes: Int = 128_000) {
    private val store = BoundedJsonFile(file, max(1, maximumFileBytes), ListSerializer(CollisionShadowReviewAnnotation.serializer()))
    private fun validate(a: List<CollisionShadowReviewAnnotation>) = when {
        !a.all { it.isStructurallyValid } -> "invalidAnnotation"
        a.map { it.candidateID }.toSet().size != a.size -> "duplicateIdentifier"
        else -> null
    }
    fun load(): List<CollisionShadowReviewAnnotation> = synchronized(LOCK) { store.read(::validate) }
    fun setReview(candidateID: String, label: CollisionShadowReviewLabel, reviewedAtMs: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        val annotation = CollisionShadowReviewAnnotation(candidateID, label, reviewedAtMs)
        val list = store.readForWrite("collision.shadow.reviewJournal.recovered", ::validate).toMutableList()
        val i = list.indexOfFirst { it.candidateID == candidateID }
        if (i >= 0) { if (list[i].label == label) return@synchronized; list[i] = annotation } else list.add(annotation)
        store.write(list.sortedBy { it.reviewedAtMs }.takeLast(max(1, retentionLimit)))
    }
    companion object { private val LOCK = Any() }
}

data class CollisionShadowTripContext(val id: String, val startedAtMs: Long)

enum class CollisionShadowSessionEndReason { TRIP_ENDED, TRIP_CHANGED, VEHICLE_CHANGED, LOCATION_COLLECTION_STOPPED, UNSUPPORTED_VEHICLE, DEVICE_MOTION_UNAVAILABLE, COORDINATOR_STOPPED }

/** Durées en secondes (comme `TimeInterval` iOS), dates en ms. */
@Serializable
data class CollisionShadowCoverageRecord(
    val id: String, val tripID: String, val tripStartedAtMs: Long, val vehicleType: VehicleType, val algorithmVersion: String, val shadowStartedAtMs: Long,
    val lastCheckpointAtMs: Long, val endedAtMs: Long? = null, val endReason: CollisionShadowSessionEndReason? = null,
    val frameCount: Int = 0, val qualifiedGPSFrameCount: Int = 0, val gapCount: Int = 0, val missingMotionDuration: Double = 0.0,
    val maximumMotionGap: Double = 0.0, val candidateCount: Int = 0, val motionErrorCount: Int = 0, val version: Int = SCHEMA_VERSION
) {
    val elapsedShadowDuration get() = max(0L, lastCheckpointAtMs - shadowStartedAtMs) / 1000.0

    val isStructurallyValid: Boolean get() {
        val endConsistent = (endedAtMs == null) == (endReason == null)
        val endOrdered = endedAtMs?.let { it >= shadowStartedAtMs && it == lastCheckpointAtMs } ?: true
        return version == SCHEMA_VERSION && algorithmVersion.isNotEmpty() && algorithmVersion.encodeToByteArray().size <= 128 &&
            tripStartedAtMs <= shadowStartedAtMs && lastCheckpointAtMs >= shadowStartedAtMs && endConsistent && endOrdered && vehicleType != VehicleType.VELO &&
            frameCount >= 0 && qualifiedGPSFrameCount >= 0 && frameCount <= MAXIMUM_FRAME_COUNT && qualifiedGPSFrameCount <= frameCount &&
            gapCount in 0..frameCount && candidateCount in 0..frameCount && motionErrorCount in 0..MAXIMUM_FRAME_COUNT &&
            elapsedShadowDuration <= MAXIMUM_SESSION_DURATION && missingMotionDuration.isFinite() && missingMotionDuration >= 0 &&
            missingMotionDuration <= elapsedShadowDuration && maximumMotionGap.isFinite() && maximumMotionGap >= 0 && maximumMotionGap <= elapsedShadowDuration
    }

    fun isMonotonicUpdate(p: CollisionShadowCoverageRecord) = id == p.id && tripID == p.tripID && tripStartedAtMs == p.tripStartedAtMs &&
        vehicleType == p.vehicleType && algorithmVersion == p.algorithmVersion && shadowStartedAtMs == p.shadowStartedAtMs && version == p.version &&
        lastCheckpointAtMs >= p.lastCheckpointAtMs && frameCount >= p.frameCount && qualifiedGPSFrameCount >= p.qualifiedGPSFrameCount &&
        gapCount >= p.gapCount && missingMotionDuration >= p.missingMotionDuration && maximumMotionGap >= p.maximumMotionGap &&
        candidateCount >= p.candidateCount && motionErrorCount >= p.motionErrorCount && (p.endedAtMs == null || this == p)

    companion object {
        const val SCHEMA_VERSION = 1
        const val MAXIMUM_SESSION_DURATION = 7 * 24 * 3600.0
        const val MAXIMUM_FRAME_COUNT = 100_000_000
    }
}

/** Vue minimale d'un trajet persisté (sans trace ni position). */
data class CollisionShadowFinalizedTripEvidence(val id: String, val startMs: Long, val endMs: Long, val drivingDuration: Double, val distanceKm: Double, val vehicleType: VehicleType) {
    val isStructurallyValid get() = endMs >= startMs && drivingDuration.isFinite() && drivingDuration > 0 && distanceKm.isFinite() && distanceKm > 0 && vehicleType != VehicleType.VELO
}

data class CollisionShadowCoverageSummary(
    val observationStartedAtMs: Long?, val observationEndedAtMs: Long?, val sessionCount: Int, val completedSessionCount: Int, val unfinishedSessionCount: Int,
    val frameCount: Int, val qualifiedGPSFrameCount: Int, val gapCount: Int, val candidateCount: Int, val motionErrorCount: Int,
    val eligibleTripCount: Int, val coveredTripCount: Int, val unmatchedSessionCount: Int, val eligibleDrivingDuration: Double,
    val monitoredDrivingDuration: Double, val estimatedMonitoredDistanceKm: Double, val matchedCandidateCount: Int,
    val isCandidateEvidenceAvailable: Boolean, val reviewedCandidateCount: Int, val realCollisionReviewCount: Int
) {
    val qualifiedGPSRatio get() = if (frameCount > 0) qualifiedGPSFrameCount.toDouble() / frameCount else null
    val monitoringCoverageRatio get() = if (eligibleDrivingDuration > 0) min(1.0, monitoredDrivingDuration / eligibleDrivingDuration) else null
    val candidatesPerThousandMonitoredKm get() = if (isCandidateEvidenceAvailable && estimatedMonitoredDistanceKm > 0) matchedCandidateCount * 1000.0 / estimatedMonitoredDistanceKm else null
    /** Part « collision réelle » parmi les seuls candidats revus : ni rappel, ni faux négatifs. */
    val realCollisionRatioAmongReviewed get() = if (reviewedCandidateCount > 0) realCollisionReviewCount.toDouble() / reviewedCandidateCount else null
    val candidateReviewCoverageRatio get() = if (isCandidateEvidenceAvailable && matchedCandidateCount > 0) reviewedCandidateCount.toDouble() / matchedCandidateCount else null
    val unfinishedSessionRatio get() = if (sessionCount > 0) unfinishedSessionCount.toDouble() / sessionCount else null
    val unmatchedSessionRatio get() = if (sessionCount > 0) unmatchedSessionCount.toDouble() / sessionCount else null
    val motionErrorsPerSession get() = if (sessionCount > 0) motionErrorCount.toDouble() / sessionCount else null

    companion object {
        fun summarize(records: List<CollisionShadowCoverageRecord>, finalizedTrips: List<CollisionShadowFinalizedTripEvidence> = emptyList(),
                      candidates: List<CollisionShadowCandidate> = emptyList(), annotations: List<CollisionShadowReviewAnnotation> = emptyList(),
                      candidateEvidenceAvailable: Boolean = true, observationEndedAtMs: Long = System.currentTimeMillis()): CollisionShadowCoverageSummary {
            val valid = records.filter { it.isStructurallyValid }
            val obsStart = valid.minOfOrNull { it.tripStartedAtMs }
            val trips = finalizedTrips.filter { t -> t.isStructurallyValid && obsStart != null && t.endMs >= obsStart && t.startMs <= observationEndedAtMs }
                .distinctBy { it.id }
            val byId = trips.associateBy { it.id }
            val matching = valid.filter { r -> byId[r.tripID]?.vehicleType == r.vehicleType }

            var monitored = 0.0; var monitoredKm = 0.0; var covered = 0
            for (t in trips) {
                val clipped = matching.filter { it.tripID == t.id && it.vehicleType == t.vehicleType }.mapNotNull { r ->
                    val start = max(r.shadowStartedAtMs, t.startMs); val end = min(min(r.lastCheckpointAtMs, t.endMs), observationEndedAtMs)
                    if (end <= start) null else Triple(start, end, min((end - start) / 1000.0, r.frameCount * CollisionShadowCoverageAccumulator.EXPECTED_FRAME_INTERVAL))
                }
                val union = unionDuration(clipped.map { it.first to it.second })
                val frameSupported = clipped.sumOf { it.third }
                val seconds = min(t.drivingDuration, min(union, frameSupported))
                if (seconds <= 0) continue
                covered++; monitored += seconds; monitoredKm += t.distanceKm * (seconds / t.drivingDuration)
            }
            val versions = valid.map { it.algorithmVersion }.toSet()
            val eligibleIds = candidates.mapNotNull { c ->
                val t = c.tripID?.let(byId::get) ?: return@mapNotNull null
                if (c.isStructurallyValid && c.algorithmVersion in versions && c.vehicleType == t.vehicleType && c.impactAtMs in t.startMs..t.endMs) c.id else null
            }.toSet()
            val reviewed = annotations.filter { it.candidateID in eligibleIds && it.isStructurallyValid }
            return CollisionShadowCoverageSummary(obsStart, if (valid.isEmpty()) null else observationEndedAtMs, valid.size,
                valid.count { it.endedAtMs != null }, valid.count { it.endedAtMs == null }, valid.sumOf { it.frameCount },
                valid.sumOf { it.qualifiedGPSFrameCount }, valid.sumOf { it.gapCount }, valid.sumOf { it.candidateCount }, valid.sumOf { it.motionErrorCount },
                trips.size, covered, valid.size - matching.size, trips.sumOf { it.drivingDuration }, monitored, monitoredKm, eligibleIds.size,
                candidateEvidenceAvailable, reviewed.size, reviewed.count { it.label == CollisionShadowReviewLabel.REAL_COLLISION })
        }

        private fun unionDuration(intervals: List<Pair<Long, Long>>): Double {
            val sorted = intervals.sortedBy { it.first }
            var cur = sorted.firstOrNull() ?: return 0.0
            var total = 0L
            for (i in sorted.drop(1)) {
                if (i.first <= cur.second) cur = cur.first to max(cur.second, i.second) else { total += cur.second - cur.first; cur = i }
            }
            return (total + cur.second - cur.first) / 1000.0
        }
    }
}

@Serializable enum class CollisionShadowCalibrationGateStatus { INSUFFICIENT_EVIDENCE, PASSED, FAILED }

/** Seuils figés avant le pilote : ils qualifient l'instrumentation et la revue, jamais la détection. */
@Serializable
data class CollisionShadowCalibrationPolicy(
    val minimumEligibleTrips: Int, val minimumMonitoredDistanceKm: Double, val minimumMonitoringCoverageRatio: Double, val minimumQualifiedGPSRatio: Double,
    val maximumUnfinishedSessionRatio: Double, val maximumUnmatchedSessionRatio: Double, val maximumMotionErrorsPerSession: Double,
    val minimumMatchedCandidates: Int, val minimumCandidateReviewCoverageRatio: Double
) {
    fun instrumentationStatus(s: CollisionShadowCoverageSummary): CollisionShadowCalibrationGateStatus {
        if (s.eligibleTripCount < minimumEligibleTrips || s.estimatedMonitoredDistanceKm < minimumMonitoredDistanceKm) return CollisionShadowCalibrationGateStatus.INSUFFICIENT_EVIDENCE
        val cov = s.monitoringCoverageRatio; val gps = s.qualifiedGPSRatio; val unf = s.unfinishedSessionRatio; val unm = s.unmatchedSessionRatio; val err = s.motionErrorsPerSession
        if (cov == null || gps == null || unf == null || unm == null || err == null) return CollisionShadowCalibrationGateStatus.FAILED
        return if (cov >= minimumMonitoringCoverageRatio && gps >= minimumQualifiedGPSRatio && unf <= maximumUnfinishedSessionRatio &&
            unm <= maximumUnmatchedSessionRatio && err <= maximumMotionErrorsPerSession) CollisionShadowCalibrationGateStatus.PASSED else CollisionShadowCalibrationGateStatus.FAILED
    }
    fun candidateReviewStatus(s: CollisionShadowCoverageSummary): CollisionShadowCalibrationGateStatus {
        if (!s.isCandidateEvidenceAvailable || s.matchedCandidateCount < minimumMatchedCandidates) return CollisionShadowCalibrationGateStatus.INSUFFICIENT_EVIDENCE
        val r = s.candidateReviewCoverageRatio ?: return CollisionShadowCalibrationGateStatus.FAILED
        return if (r >= minimumCandidateReviewCoverageRatio) CollisionShadowCalibrationGateStatus.PASSED else CollisionShadowCalibrationGateStatus.FAILED
    }
    companion object {
        const val VERSION = "collision-shadow-calibration-policy-v1"
        val CURRENT = CollisionShadowCalibrationPolicy(100, 1000.0, 0.95, 0.90, 0.02, 0.01, 0.01, 30, 0.90)
    }
}

/** Rapport agrégé local sans coordonnées. L'empreinte SHA-256 détecte une altération accidentelle, ce n'est pas une signature. */
data class CollisionShadowCalibrationReportEnvelope(val payload: JsonObject, val integritySHA256: String) {
    val instrumentationStatus get() = CollisionShadowCalibrationGateStatus.valueOf(payload["instrumentationStatus"]!!.jsonPrimitive.content)
    val candidateReviewStatus get() = CollisionShadowCalibrationGateStatus.valueOf(payload["candidateReviewStatus"]!!.jsonPrimitive.content)
    val hasValidIntegrity get() = sha256Hex(canonical(payload)) == integritySHA256
    fun encoded(): String = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(),
        JsonObject(sortedMapOf("integritySHA256" to JsonPrimitive(integritySHA256), "payload" to sort(payload))))

    companion object {
        const val SCHEMA_VERSION = 1
        /** Relit un rapport exporté ; `hasValidIntegrity` signale toute altération. */
        fun decode(text: String): CollisionShadowCalibrationReportEnvelope {
            val root = Json.parseToJsonElement(text).jsonObject
            return CollisionShadowCalibrationReportEnvelope(root["payload"]!!.jsonObject, root["integritySHA256"]!!.jsonPrimitive.content)
        }
        fun make(s: CollisionShadowCoverageSummary, algorithmVersion: String, generatedAtMs: Long = System.currentTimeMillis(),
                 policy: CollisionShadowCalibrationPolicy = CollisionShadowCalibrationPolicy.CURRENT): CollisionShadowCalibrationReportEnvelope {
            fun n(v: Double?) = v?.let { JsonPrimitive(it) } ?: JsonNull
            fun l(v: Long?) = v?.let { JsonPrimitive(it) } ?: JsonNull
            val metrics = buildJsonObject {
                put("sessionCount", s.sessionCount); put("completedSessionCount", s.completedSessionCount); put("unfinishedSessionCount", s.unfinishedSessionCount)
                put("unmatchedSessionCount", s.unmatchedSessionCount); put("frameCount", s.frameCount); put("qualifiedGPSFrameCount", s.qualifiedGPSFrameCount)
                put("gapCount", s.gapCount); put("motionErrorCount", s.motionErrorCount); put("eligibleTripCount", s.eligibleTripCount); put("coveredTripCount", s.coveredTripCount)
                put("eligibleDrivingDurationSeconds", s.eligibleDrivingDuration); put("monitoredDrivingDurationSeconds", s.monitoredDrivingDuration)
                put("estimatedMonitoredDistanceKm", s.estimatedMonitoredDistanceKm); put("matchedCandidateCount", s.matchedCandidateCount)
                put("reviewedCandidateCount", s.reviewedCandidateCount); put("realCollisionReviewCount", s.realCollisionReviewCount)
                put("monitoringCoverageRatio", n(s.monitoringCoverageRatio)); put("qualifiedGPSRatio", n(s.qualifiedGPSRatio))
                put("candidateReviewCoverageRatio", n(s.candidateReviewCoverageRatio)); put("candidatesPerThousandMonitoredKm", n(s.candidatesPerThousandMonitoredKm))
                put("realCollisionRatioAmongReviewed", n(s.realCollisionRatioAmongReviewed)); put("motionErrorsPerSession", n(s.motionErrorsPerSession))
            }
            val payload = buildJsonObject {
                put("schemaVersion", SCHEMA_VERSION); put("generatedAt", generatedAtMs); put("observationStartedAt", l(s.observationStartedAtMs))
                put("observationEndedAt", l(s.observationEndedAtMs)); put("algorithmVersion", algorithmVersion); put("policyVersion", CollisionShadowCalibrationPolicy.VERSION)
                put("scope", "local_aggregate_without_coordinates"); put("instrumentationStatus", policy.instrumentationStatus(s).name)
                put("candidateReviewStatus", policy.candidateReviewStatus(s).name)
                put("policy", Json.encodeToJsonElement(CollisionShadowCalibrationPolicy.serializer(), policy)); put("metrics", metrics)
                put("limitations", JsonArray(listOf("not_collision_recall", "not_false_negative_rate", "not_protection_readiness",
                    "monitored_distance_is_time_prorated", "sha256_integrity_is_not_authenticity").map(::JsonPrimitive)))
            }
            return CollisionShadowCalibrationReportEnvelope(payload, sha256Hex(canonical(payload)))
        }

        private fun sort(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(e.entries.associate { it.key to sort(it.value) }.toSortedMap())
            is JsonArray -> JsonArray(e.map(::sort))
            else -> e
        }
        private fun canonical(p: JsonObject) = Json.encodeToString(JsonElement.serializer(), sort(p)).encodeToByteArray()
        private fun sha256Hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}

class CollisionShadowCoverageAccumulator(context: CollisionShadowTripContext, vehicleType: VehicleType, startedAtMs: Long, sessionID: String = UUID.randomUUID().toString()) {
    var record = CollisionShadowCoverageRecord(sessionID, context.id, context.startedAtMs, vehicleType, CollisionDetectionEngine.ALGORITHM_VERSION, startedAtMs, startedAtMs)
        private set
    private var lastFrameAtMs: Long? = null

    /** Retourne vrai si un trou de signal (> 1 s) a été observé. */
    fun ingest(frame: CollisionSensorFrame, hasQualifiedGPS: Boolean): Boolean {
        if (record.endedAtMs != null || frame.timestampMs < record.shadowStartedAtMs || lastFrameAtMs?.let { frame.timestampMs < it } == true) return false
        var gapObserved = false
        lastFrameAtMs?.let { last ->
            val gap = (frame.timestampMs - last) / 1000.0
            if (gap > GAP_THRESHOLD) {
                record = record.copy(gapCount = record.gapCount + 1, missingMotionDuration = record.missingMotionDuration + max(0.0, gap - EXPECTED_FRAME_INTERVAL),
                    maximumMotionGap = max(record.maximumMotionGap, gap))
                gapObserved = true
            }
        }
        record = record.copy(frameCount = record.frameCount + 1, qualifiedGPSFrameCount = record.qualifiedGPSFrameCount + if (hasQualifiedGPS) 1 else 0,
            lastCheckpointAtMs = frame.timestampMs)
        lastFrameAtMs = frame.timestampMs
        return gapObserved
    }
    fun noteCandidate(atMs: Long) { if (record.endedAtMs == null) { record = record.copy(candidateCount = record.candidateCount + 1); checkpoint(atMs) } }
    fun noteMotionError(atMs: Long) { if (record.endedAtMs == null) { record = record.copy(motionErrorCount = record.motionErrorCount + 1); checkpoint(atMs) } }
    fun checkpoint(atMs: Long) { if (record.endedAtMs == null) record = record.copy(lastCheckpointAtMs = max(record.lastCheckpointAtMs, atMs)) }
    fun finish(atMs: Long, reason: CollisionShadowSessionEndReason) {
        if (record.endedAtMs != null) return
        val end = max(record.lastCheckpointAtMs, atMs)
        record = record.copy(lastCheckpointAtMs = end, endedAtMs = end, endReason = reason)
    }
    companion object { const val GAP_THRESHOLD = 1.0; const val EXPECTED_FRAME_INTERVAL = 1.0 / 50.0 }
}

class CollisionShadowCoverageJournal(file: File, private val retentionLimit: Int = 100, maximumFileBytes: Int = 256_000) {
    private val store = BoundedJsonFile(file, max(1, maximumFileBytes), ListSerializer(CollisionShadowCoverageRecord.serializer()))
    private fun validate(r: List<CollisionShadowCoverageRecord>) = when {
        !r.all { it.isStructurallyValid } -> "invalidRecord"
        r.map { it.id }.toSet().size != r.size -> "duplicateIdentifier"
        else -> null
    }
    fun load(): List<CollisionShadowCoverageRecord> = synchronized(LOCK) { store.read(::validate) }
    fun upsert(record: CollisionShadowCoverageRecord) = synchronized(LOCK) {
        if (!record.isStructurallyValid) throw BoundedJsonFile.Integrity("invalidRecord")
        val list = store.readForWrite("collision.shadow.coverageJournal.recovered", ::validate).toMutableList()
        val i = list.indexOfFirst { it.id == record.id }
        if (i >= 0) {
            if (!record.isMonotonicUpdate(list[i])) throw BoundedJsonFile.Integrity("conflictingSession")
            if (list[i] == record) return@synchronized
            list[i] = record
        } else list.add(record)
        store.write(list.sortedBy { it.shadowStartedAtMs }.takeLast(max(1, retentionLimit)))
    }
    companion object { private val LOCK = Any() }
}
