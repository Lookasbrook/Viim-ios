package com.yamstack.viim.sensors

import kotlin.math.abs

object SensorFiltering {
    fun lowPass(raw: Double, previousFiltered: Double, alpha: Double): Double =
        alpha * raw + (1 - alpha) * previousFiltered

    fun isGpsConfirmedSpeedChange(previousKmh: Double, currentKmh: Double): Boolean =
        abs(currentKmh - previousKmh) > 5
}
