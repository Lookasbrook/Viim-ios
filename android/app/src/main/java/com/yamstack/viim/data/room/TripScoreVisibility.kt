package com.yamstack.viim.data.room

/** Historical raw scores are preserved; known insufficient GPS coverage hides them on read. */
object TripScoreVisibility {
    fun scores(trip: TripEntity): List<Int?> {
        val hidden = trip.coverageRatio?.let { !it.isFinite() || it < 0.8 } == true ||
            trip.qualityConfidence == "needsReview" || trip.qualityConfidence == "rejected"
        return if (hidden) List(5) { null } else listOf(trip.score, trip.speedScore, trip.fluidityScore, trip.vigilanceScore, trip.ecoScore)
    }
}
