package com.yamstack.viim.ui

import android.content.Context
import com.yamstack.viim.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Portage de `DrivingValueFormatter` (TripManager.swift). */
object ViimFormat {
    private val locale = Locale.FRANCE
    fun distance(c: Context, km: Double) = String.format(locale, c.getString(R.string.format_distance_km), km)
    fun duration(c: Context, seconds: Long): String = if (seconds >= 3600)
        String.format(locale, c.getString(R.string.format_duration_hoursMinutes), seconds / 3600, (seconds % 3600) / 60)
    else String.format(locale, c.getString(R.string.format_duration_minutes), maxOf(0L, seconds / 60))
    fun speed(c: Context, kmh: Double) = String.format(locale, c.getString(R.string.format_speed_kmh), kmh)
    fun score(c: Context, score: Int?) = score?.toString() ?: c.getString(R.string.format_score_empty)
    fun liters(liters: Double) = String.format(locale, "%.1f L", liters)
    fun tripDate(ms: Long): String = DateTimeFormatter.ofPattern("d MMMM, HH:mm", locale).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun time(ms: Long): String = DateTimeFormatter.ofPattern("HH:mm", locale).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun percent(ratio: Double) = String.format(locale, "%.0f %%", ratio * 100)
}
