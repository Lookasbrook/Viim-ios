package com.yamstack.viim.core

import kotlin.math.*

enum class QualityConfidence { RELIABLE, PARTIAL, NEEDS_REVIEW, REJECTED; companion object }
enum class QualityReason { COMPLETE, TRIP_TOO_SHORT, GPS_INSUFFICIENT, GPS_ACCURACY_TOO_LOW, GPS_COVERAGE_INCOMPLETE, IMPOSSIBLE_SPEED, TOO_MANY_REJECTED_SEGMENTS }
data class QualityAssessment(
    val score: Int, val confidence: QualityConfidence, val reasons: List<QualityReason>,
    val activeDurationSec: Int, val stationaryTailSec: Int, val gpsAccuracyAvg: Double, val gpsAccuracyP95: Double,
    val rejectedSegments: Int, val validSegments: Int, val maxGapSec: Double, val p95GapSec: Double,
    val coverageRatio: Double, val burstCount: Int, val distanceMeters: Double
) { val shouldPersist get() = confidence != QualityConfidence.REJECTED }

object TripQualityV4 {
    const val formulaVersion = "trip-quality-v4"
    fun evaluate(startMs: Long, endMs: Long, samples: List<LocationSample>, vehicle: VehicleType): QualityAssessment {
        val duration = max(0.0, (endMs.toDouble() - startMs.toDouble()) / 1000.0)
        val valid = TripDistanceCalculator.validSamples(samples)
        val bounded = valid.filter { it.timestampMs in startMs..endMs }
        val first = bounded.firstOrNull()
        var moving: LocationSample? = first?.takeIf(::hasMovement)
        var anchor = first
        bounded.drop(1).forEach { current ->
            val previous = anchor ?: return@forEach
            val distance = TripDistanceCalculator.segmentDistance(previous, current, vehicle) ?: return@forEach
            val elapsed = max(current.timestampMs.toDouble() - previous.timestampMs.toDouble(), current.receivedAtMs.toDouble() - previous.receivedAtMs.toDouble()) / 1000
            val impliedSpeed = if (elapsed > 0) distance / elapsed * 3.6 else 0.0
            if (hasMovement(current) || distance > 0 && impliedSpeed > 3) moving = current
            if (distance > 0 || hasMovement(current)) anchor = current
        }
        val active = if (moving == null || first == null) 0.0 else min(duration, max(0.0, max(
            (moving!!.timestampMs.toDouble() - startMs.toDouble()) / 1000,
            (moving!!.receivedAtMs.toDouble() - first.receivedAtMs.toDouble()) / 1000)))
        val firstReceipt = valid.minOfOrNull { it.receivedAtMs }
        val timestamps = valid.map { sample ->
            val gps = sample.timestampMs.toDouble() - startMs.toDouble()
            val receipt = firstReceipt?.let { sample.receivedAtMs.toDouble() - it.toDouble() } ?: gps
            max(gps, receipt) / 1000
        }.filter { it >= 0 && it <= active }.sorted()
        val gaps = (listOf(0.0) + timestamps + listOf(active)).distinct().sorted().zipWithNext { a, b -> max(0.0, b - a) }
        val maxGap = if (active > 0 && timestamps.isEmpty()) active else gaps.maxOrNull() ?: 0.0
        val p95Gap = if (active > 0 && timestamps.isEmpty()) active else percentile(gaps, .95) ?: 0.0
        val coverage = if (active > 0 && timestamps.isNotEmpty()) (gaps.sumOf { min(it, 180.0) } / active).coerceIn(0.0, 1.0) else 0.0
        val bursts = if (timestamps.isEmpty()) 0 else 1 + gaps.count { it > 180 }
        val accuracies = samples.map { it.horizontalAccuracyMeters.toDouble() }.filter { it.isFinite() && it >= 0 }
        val avg = accuracies.takeIf { it.isNotEmpty() }?.average() ?: -1.0
        val p95 = percentile(accuracies, .95) ?: -1.0
        val analysis = TripDistanceCalculator.analyze(valid, vehicle)
        val reasons = mutableListOf<QualityReason>(); var penalty = 0; var reject = false
        if (duration < 60 || active < 60) { penalty += 40; reject = true; reasons += QualityReason.TRIP_TOO_SHORT }
        if (valid.size < 5) { penalty += 30; reject = true; reasons += QualityReason.GPS_INSUFFICIENT }
        if (avg > 50) { penalty += 15; reasons += QualityReason.GPS_ACCURACY_TOO_LOW }
        if (p95 > 100) { penalty += 30; reject = true; reasons += QualityReason.GPS_ACCURACY_TOO_LOW }
        if (analysis.rejectedSegments > 0) { penalty += min(35, 10 + analysis.rejectedSegments * 10); reasons += QualityReason.IMPOSSIBLE_SPEED }
        val segments = analysis.validSegments + analysis.rejectedSegments
        if (segments > 0 && analysis.rejectedSegments.toDouble() / segments > .2) { penalty += 20; reject = true; reasons += QualityReason.TOO_MANY_REJECTED_SEGMENTS }
        if (maxGap > 180) { penalty += 20; reasons += QualityReason.GPS_COVERAGE_INCOMPLETE }
        if (maxGap > 600) penalty += 20
        if (coverage > 0 && coverage < .8) { penalty += 15; reasons += QualityReason.GPS_COVERAGE_INCOMPLETE }
        if (valid.size < 2 || analysis.distanceMeters < 80) {
            penalty += 40; reject = true
            reasons += if (valid.size < 2) QualityReason.GPS_INSUFFICIENT else if (analysis.validSegments == 0 && analysis.rejectedSegments > 0) QualityReason.IMPOSSIBLE_SPEED else QualityReason.TRIP_TOO_SHORT
        }
        val score = (100 - penalty).coerceIn(0, 100)
        val confidence = when { reject || score < 50 -> QualityConfidence.REJECTED; score >= 85 -> QualityConfidence.RELIABLE; score >= 65 -> QualityConfidence.PARTIAL; else -> QualityConfidence.NEEDS_REVIEW }
        return QualityAssessment(score, confidence, reasons.distinct().ifEmpty { listOf(QualityReason.COMPLETE) }, active.roundToInt(), (duration - active).roundToInt(), avg, p95,
            analysis.rejectedSegments, analysis.validSegments, maxGap, p95Gap, coverage, bursts, analysis.distanceMeters)
    }
    private fun hasMovement(sample: LocationSample) = sample.speedKmh.isFinite() && sample.speedKmh > 3 && sample.horizontalAccuracyMeters in 0f..50f && sample.speedAccuracyMetersPerSecond != null && sample.speedAccuracyMetersPerSecond in 0f..3f
    private fun percentile(values: List<Double>, p: Double): Double? = values.sorted().let { if (it.isEmpty()) null else it[ceil((it.size - 1) * p).toInt().coerceIn(0, it.lastIndex)] }
}
