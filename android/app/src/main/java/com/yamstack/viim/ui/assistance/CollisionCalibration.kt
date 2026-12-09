package com.yamstack.viim.ui.assistance

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yamstack.viim.R
import com.yamstack.viim.app.viim
import com.yamstack.viim.core.VehicleType
import com.yamstack.viim.diagnostics.ViimDiagnostics
import com.yamstack.viim.safety.*
import com.yamstack.viim.trip.StoredTrip
import com.yamstack.viim.ui.ViimFormat
import com.yamstack.viim.ui.design.ViimCard
import com.yamstack.viim.ui.design.ViimColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Portage de `CollisionCalibrationReviewStore` : revue locale des candidats, couverture et rapport agrégé. */
class CollisionCalibrationReviewStore(
    private val candidates: CollisionShadowJournal,
    private val reviews: CollisionShadowReviewJournal,
    private val coverage: CollisionShadowCoverageJournal
) {
    data class State(
        val pending: List<CollisionShadowCandidate> = emptyList(), val unavailable: Boolean = false,
        val summary: CollisionShadowCoverageSummary? = null, val report: CollisionShadowCalibrationReportEnvelope? = null, val coverageUnavailable: Boolean = false
    )

    fun load(trips: List<StoredTrip>, nowMs: Long = System.currentTimeMillis()): State {
        var loaded = emptyList<CollisionShadowCandidate>(); var annotations = emptyList<CollisionShadowReviewAnnotation>(); var evidence = false
        var state = try {
            loaded = candidates.load(); annotations = reviews.load(); evidence = true
            State(pending = pending(loaded, annotations))
        } catch (e: Exception) { ViimDiagnostics.log("collision.shadow.review.load failed=true error=${e.javaClass.simpleName}"); State(unavailable = true) }
        state = try {
            val records = coverage.load().filter { it.algorithmVersion == CollisionDetectionEngine.ALGORITHM_VERSION }
            val summary = CollisionShadowCoverageSummary.summarize(records, trips.mapNotNull(::finalizedTripEvidence), loaded, annotations, evidence, nowMs)
            state.copy(summary = summary, report = CollisionShadowCalibrationReportEnvelope.make(summary, CollisionDetectionEngine.ALGORITHM_VERSION))
        } catch (e: Exception) { ViimDiagnostics.log("collision.shadow.coverage.load failed=true error=${e.javaClass.simpleName}"); state.copy(coverageUnavailable = true) }
        return state
    }

    /** Refuse une étiquette pour un candidat inconnu. */
    fun review(candidateID: String, label: CollisionShadowReviewLabel) {
        if (candidates.load().none { it.id == candidateID }) throw IllegalStateException("candidateMissing")
        reviews.setReview(candidateID, label)
    }

    companion object {
        fun pending(c: List<CollisionShadowCandidate>, a: List<CollisionShadowReviewAnnotation>): List<CollisionShadowCandidate> {
            val reviewed = a.map { it.candidateID }.toSet()
            return c.filter { it.id !in reviewed }.sortedByDescending { it.impactAtMs }
        }

        fun finalizedTripEvidence(t: StoredTrip): CollisionShadowFinalizedTripEvidence? {
            if (!t.isTrustedForDisplay || t.vehicleType == VehicleType.VELO || t.durationSec <= 0 || !t.distanceKm.isFinite() || t.distanceKm <= 0 || t.endMs < t.startMs) return null
            return CollisionShadowFinalizedTripEvidence(t.id, t.startMs, t.endMs, t.durationSec.toDouble(), t.distanceKm, t.vehicleType)
        }
    }
}

private val CollisionShadowReviewLabel.res get() = when (this) {
    CollisionShadowReviewLabel.NO_UNUSUAL_EVENT -> R.string.assistance_collisionCalibration_label_noUnusualEvent
    CollisionShadowReviewLabel.HARD_BRAKING -> R.string.assistance_collisionCalibration_label_hardBraking
    CollisionShadowReviewLabel.ROAD_IMPACT -> R.string.assistance_collisionCalibration_label_roadImpact
    CollisionShadowReviewLabel.PHONE_MOVEMENT -> R.string.assistance_collisionCalibration_label_phoneMovement
    CollisionShadowReviewLabel.REAL_COLLISION -> R.string.assistance_collisionCalibration_label_realCollision
    CollisionShadowReviewLabel.UNCERTAIN -> R.string.assistance_collisionCalibration_label_uncertain
}

private val CollisionShadowCalibrationGateStatus.res get() = when (this) {
    CollisionShadowCalibrationGateStatus.INSUFFICIENT_EVIDENCE -> R.string.assistance_collisionCalibration_gate_insufficient
    CollisionShadowCalibrationGateStatus.PASSED -> R.string.assistance_collisionCalibration_gate_passed
    CollisionShadowCalibrationGateStatus.FAILED -> R.string.assistance_collisionCalibration_gate_failed
}

/** Portage de `CollisionCalibrationReviewView` (build debug uniquement, comme sur iOS). */
@Composable
fun CollisionCalibrationReviewContent() {
    val context = LocalContext.current
    val graph = context.viim
    val store = remember { CollisionCalibrationReviewStore(graph.collisionShadowJournal, graph.collisionReviewJournal, graph.collisionCoverageJournal) }
    val trips by graph.tripManager.state.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<Int?>(null) }
    val state by produceState(CollisionCalibrationReviewStore.State(), refresh, trips.recentTrips) {
        value = withContext(Dispatchers.IO) { store.load(trips.recentTrips) }
    }
    fun pct(r: Double?) = r?.let { String.format(Locale.FRANCE, "%.0f %%", it * 100) } ?: "--"

    ViimCard {
        Text(stringResource(R.string.assistance_collisionCalibration_disclaimer), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ViimColors.warningText)
    }
    ViimCard {
        Text(stringResource(R.string.assistance_collisionCalibration_coverage_title), fontWeight = FontWeight.Bold)
        val s = state.summary
        when {
            state.coverageUnavailable -> Text(stringResource(R.string.assistance_collisionCalibration_coverage_unavailable), fontSize = 12.sp, color = ViimColors.warningText)
            s != null && s.sessionCount > 0 -> {
                Metric(R.string.assistance_collisionCalibration_coverage_sessions, "${s.sessionCount}")
                Metric(R.string.assistance_collisionCalibration_coverage_gps, pct(s.qualifiedGPSRatio))
                Metric(R.string.assistance_collisionCalibration_coverage_gaps, "${s.gapCount}")
                state.report?.let {
                    Metric(R.string.assistance_collisionCalibration_coverage_instrumentationGate, stringResource(it.instrumentationStatus.res))
                    Metric(R.string.assistance_collisionCalibration_coverage_reviewGate, stringResource(it.candidateReviewStatus.res))
                }
                Metric(R.string.assistance_collisionCalibration_coverage_driving, pct(s.monitoringCoverageRatio))
                Metric(R.string.assistance_collisionCalibration_coverage_candidateRate, s.candidatesPerThousandMonitoredKm?.let { String.format(Locale.FRANCE, "%.1f", it) } ?: "--")
                Metric(R.string.assistance_collisionCalibration_coverage_reviewedRatio, pct(s.realCollisionRatioAmongReviewed))
                Text(stringResource(R.string.assistance_collisionCalibration_coverage_detail__lld__lld__lld, s.completedSessionCount, s.unfinishedSessionCount, s.motionErrorCount),
                    fontSize = 11.sp, color = ViimColors.muted)
                Text(stringResource(R.string.assistance_collisionCalibration_coverage_tripDetail__lld__lld__lld___1f, s.coveredTripCount, s.eligibleTripCount,
                    s.unmatchedSessionCount, s.estimatedMonitoredDistanceKm), fontSize = 11.sp, color = ViimColors.muted)
            }
            else -> Text(stringResource(R.string.assistance_collisionCalibration_coverage_empty), fontSize = 12.sp, color = ViimColors.muted)
        }
    }
    state.report?.let { report ->
        OutlinedButton(onClick = {
            try {
                // Agrégat local sans coordonnées ; l'utilisateur choisit lui-même le destinataire.
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json")
                    .putExtra(Intent.EXTRA_SUBJECT, "Viim-Collision-Calibration-v1.json").putExtra(Intent.EXTRA_TEXT, report.encoded()), null))
                ViimDiagnostics.log("collision.shadow.report.export created=true integrityValid=${report.hasValidIntegrity}")
            } catch (e: Exception) { error = R.string.assistance_collisionCalibration_report_exportError }
        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.assistance_collisionCalibration_report_export)) }
    }
    error?.let { Text(stringResource(it), color = ViimColors.danger, fontSize = 12.sp) }
    when {
        state.unavailable -> ViimCard {
            Text(stringResource(R.string.assistance_collisionCalibration_unavailable_title), fontWeight = FontWeight.Bold, color = ViimColors.warningText)
            Text(stringResource(R.string.assistance_collisionCalibration_unavailable_detail), fontSize = 13.sp)
        }
        state.pending.isEmpty() -> ViimCard {
            Text(stringResource(R.string.assistance_collisionCalibration_empty_title), fontWeight = FontWeight.Bold, color = ViimColors.blue)
            Text(stringResource(R.string.assistance_collisionCalibration_empty_detail), fontSize = 13.sp)
        }
        else -> state.pending.forEach { c ->
            ViimCard {
                Text(stringResource(R.string.assistance_collisionCalibration_event_title), fontWeight = FontWeight.Bold)
                Text(ViimFormat.tripDate(c.impactAtMs), fontSize = 12.sp, color = ViimColors.muted)
                Text(String.format(Locale.FRANCE, stringResource(R.string.assistance_collisionCalibration_peakG), c.peakUserAccelerationG), fontSize = 12.sp)
                Text(String.format(Locale.FRANCE, stringResource(R.string.assistance_collisionCalibration_speedLoss), c.speedLossKmh), fontSize = 12.sp)
                c.predictedProbability?.let { prob ->
                    Text(
                        String.format(
                            Locale.FRANCE,
                            stringResource(R.string.assistance_collisionCalibration_vnextProb),
                            prob * 100.0,
                            c.severityTier ?: "--"
                        ),
                        fontSize = 12.sp,
                        color = ViimColors.navy
                    )
                }
                c.gravityTiltChangeDeg?.let { tilt ->
                    Text(String.format(Locale.FRANCE, stringResource(R.string.assistance_collisionCalibration_vnextTilt), tilt), fontSize = 12.sp, color = ViimColors.muted)
                }
                c.gpsDropoutPost?.let { dropout ->
                    val yesNo = stringResource(if (dropout) R.string.assistance_collisionCalibration_yes else R.string.assistance_collisionCalibration_no)
                    Text(stringResource(R.string.assistance_collisionCalibration_vnextGpsDropout, yesNo), fontSize = 12.sp, color = ViimColors.muted)
                }
                Text(stringResource(R.string.assistance_collisionCalibration_labelAction), fontWeight = FontWeight.SemiBold)
                CollisionShadowReviewLabel.entries.forEach { label ->
                    TextButton(onClick = {
                        error = try { store.review(c.id, label); null } catch (e: Exception) { R.string.assistance_collisionCalibration_reviewError }
                        refresh++
                    }) { Text(stringResource(label.res)) }
                }
            }
        }
    }
}

@Composable
private fun Metric(label: Int, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(stringResource(label), fontSize = 12.sp, color = ViimColors.muted, modifier = Modifier.weight(1f))
    Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold)
}
