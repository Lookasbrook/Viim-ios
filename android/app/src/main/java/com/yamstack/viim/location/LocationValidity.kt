package com.yamstack.viim.location

object LocationValidity {
    fun isUsable(latitude: Double, longitude: Double, horizontalAccuracyMeters: Float?, measuredAtMs: Long, receivedAtMs: Long): Boolean {
        val age = receivedAtMs.toDouble() - measuredAtMs.toDouble()
        return horizontalAccuracyMeters != null && horizontalAccuracyMeters.isFinite() && horizontalAccuracyMeters in 0f..100f &&
            latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0 &&
            age in -5_000.0..900_000.0
    }
}
