package com.yamstack.viim.trip

import com.yamstack.viim.core.VehicleType
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class DrivingCriterionKind { SPEED, SMOOTHNESS, ECO }

data class WeeklyTrend(
    val currentScore: Int,
    val previousScore: Int,
    val delta: Int,
    val currentTripCount: Int,
    val previousTripCount: Int,
    val currentKm: Double,
    val previousKm: Double
)

/**
 * Calculs purs d'analyse de conduite pour « Votre conduite ».
 * Aucune dépendance Android pour rester testable en JVM pure.
 */
object DrivingInsights {
    private const val MIN_WEEKLY_RELIABLE_TRIPS = 3
    private const val NIGHT_WARNING_SHARE_PERCENT = 30

    fun litersPer100Km(summary: DrivingSummary): Double? {
        val liters = summary.fuelLiters ?: return null
        if (!liters.isFinite() || summary.fuelEligibleKm <= 0.0) return null
        return (liters / summary.fuelEligibleKm) * 100.0
    }

    fun avgCostPerTripMinor(summary: DrivingSummary): Long? {
        val cost = summary.fuelCostMinorUnits ?: return null
        if (summary.fuelCostEligibleTripCount <= 0) return null
        return (cost.toDouble() / summary.fuelCostEligibleTripCount).roundToLong()
    }

    fun avgCostPer100KmMinor(summary: DrivingSummary): Long? {
        val cost = summary.fuelCostMinorUnits ?: return null
        if (summary.fuelCostEligibleKm <= 0.0) return null
        return ((cost.toDouble() / summary.fuelCostEligibleKm) * 100.0).roundToLong()
    }

    fun avgSpeedKmh(summary: DrivingSummary): Double? {
        if (summary.includedTripCount <= 0 || summary.totalDurationSec <= 0L) return null
        return summary.totalKm / (summary.totalDurationSec / 3600.0)
    }

    fun avgDistanceKm(summary: DrivingSummary): Double? {
        if (summary.includedTripCount <= 0) return null
        return summary.totalKm / summary.includedTripCount
    }

    fun nightSharePercent(summary: DrivingSummary): Int? {
        if (summary.includedTripCount <= 0 || summary.totalDurationSec <= 0L) return null
        return ((summary.nightDurationSec.toDouble() * 100.0) / summary.totalDurationSec.toDouble())
            .roundToInt()
            .coerceIn(0, 100)
    }

    fun weeklyTrend(last7Days: DrivingSummary, previous7Days: DrivingSummary): WeeklyTrend? {
        val curScore = last7Days.avgScore ?: return null
        val prevScore = previous7Days.avgScore ?: return null
        if (last7Days.scoreEligibleTripCount < MIN_WEEKLY_RELIABLE_TRIPS ||
            previous7Days.scoreEligibleTripCount < MIN_WEEKLY_RELIABLE_TRIPS
        ) return null
        return WeeklyTrend(
            currentScore = curScore,
            previousScore = prevScore,
            delta = curScore - prevScore,
            currentTripCount = last7Days.includedTripCount,
            previousTripCount = previous7Days.includedTripCount,
            currentKm = last7Days.totalKm,
            previousKm = previous7Days.totalKm
        )
    }

    fun weakestCriterion(summary: DrivingSummary): DrivingCriterionKind? {
        val entries = listOfNotNull(
            summary.avgSpeedScore?.let { DrivingCriterionKind.SPEED to it },
            summary.avgFluidityScore?.let { DrivingCriterionKind.SMOOTHNESS to it },
            summary.avgEcoScore?.let { DrivingCriterionKind.ECO to it }
        )
        return entries.minByOrNull { it.second }?.first
    }

    /**
     * Conseil dynamique en français clair, vouvoiement, <= 12 mots, commençant par un verbe.
     */
    fun dynamicAdvice(summary: DrivingSummary, vehicle: VehicleType = VehicleType.VOITURE): String {
        val weakest = listOfNotNull(
            summary.avgSpeedScore?.let { DrivingCriterionKind.SPEED to it },
            summary.avgFluidityScore?.let { DrivingCriterionKind.SMOOTHNESS to it },
            summary.avgEcoScore?.let { DrivingCriterionKind.ECO to it }
        ).minByOrNull { it.second }

        val nightShare = nightSharePercent(summary) ?: 0
        val consumption = litersPer100Km(summary)
        val highConsumptionThreshold = if (vehicle == VehicleType.MOTO) 4.5 else 10.0

        return when {
            weakest != null && weakest.second < 70 -> adviceForCriterion(weakest.first)
            nightShare >= NIGHT_WARNING_SHARE_PERCENT -> "Vérifiez vos feux et réduisez votre allure la nuit."
            consumption != null && consumption >= highConsumptionThreshold -> "Allégez les accélérations pour faire baisser votre consommation."
            weakest != null && weakest.second < 80 -> adviceForCriterion(weakest.first)
            else -> "Maintenez cette conduite calme et régulière sur vos trajets."
        }
    }

    private fun adviceForCriterion(kind: DrivingCriterionKind): String = when (kind) {
        DrivingCriterionKind.SPEED -> "Réduisez votre vitesse en ville pour gagner en sécurité."
        DrivingCriterionKind.SMOOTHNESS -> "Anticipez vos freinages pour rouler avec plus de douceur."
        DrivingCriterionKind.ECO -> "Stabilisez votre allure pour économiser du carburant au quotidien."
    }
}
