package com.yamstack.viim.location

import com.yamstack.viim.core.LocationSample

/** Live display state only; persistence and collection evidence are handled separately. */
class LiveLocationState {
    var latestLocation: LocationSample? = null
        private set
    private var publishedSpeed: Double? = null
    private var measuredAtMs: Long? = null

    fun ingest(sample: LocationSample) {
        val latest = latestLocation
        if (latest == null || sample.timestampMs >= latest.timestampMs) {
            latestLocation = sample
            if (isFresh(sample.timestampMs, sample.receivedAtMs)) {
                measuredAtMs = sample.timestampMs
                publishedSpeed = sample.speedKmh
            } else {
                measuredAtMs = null
                publishedSpeed = null
            }
        }
    }
    fun currentSpeedKmh(nowMs: Long): Double? = if (isFresh(measuredAtMs, nowMs)) publishedSpeed else null
    fun clear() { latestLocation = null; measuredAtMs = null; publishedSpeed = null }
    companion object {
        fun isFresh(measuredAtMs: Long?, nowMs: Long): Boolean {
            if (measuredAtMs == null) return false
            val age = nowMs.toDouble() - measuredAtMs.toDouble()
            return age >= 0 && age < 15_000
        }
    }
}
