package com.naryzach.skilog.core

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

enum class UnitSystem(val label: String, val blurb: String) {
    IMPERIAL("Imperial", "mph, feet, miles"),
    METRIC("Metric", "km/h, metres, kilometres");

    companion object {
        /** US, Liberia and Myanmar use imperial; everybody else metric. */
        fun localeDefault(locale: Locale = Locale.getDefault()): UnitSystem =
            if (locale.country in setOf("US", "LR", "MM")) IMPERIAL else METRIC
    }
}

/** All the number-to-text rules in one place so every screen, the notification and the exports agree. */
object Units {
    const val METRES_PER_FOOT = 0.3048
    const val METRES_PER_MILE = 1609.344
    private const val MPS_TO_MPH = 2.2369363
    private const val MPS_TO_KMH = 3.6

    fun speedValue(mps: Double, u: UnitSystem): Double = mps * if (u == UnitSystem.IMPERIAL) MPS_TO_MPH else MPS_TO_KMH
    fun speedLabel(u: UnitSystem): String = if (u == UnitSystem.IMPERIAL) "mph" else "km/h"
    fun speed(mps: Double, u: UnitSystem, decimals: Int = 0): String = "${num(speedValue(mps, u), decimals)} ${speedLabel(u)}"

    /** Small vertical measures: feet or metres. */
    fun heightValue(m: Double, u: UnitSystem): Double = if (u == UnitSystem.IMPERIAL) m / METRES_PER_FOOT else m
    fun heightLabel(u: UnitSystem): String = if (u == UnitSystem.IMPERIAL) "ft" else "m"
    fun height(m: Double, u: UnitSystem): String = "${num(heightValue(m, u), 0)} ${heightLabel(u)}"

    /** Long distances: miles or kilometres. */
    fun distanceValue(m: Double, u: UnitSystem): Double = if (u == UnitSystem.IMPERIAL) m / METRES_PER_MILE else m / 1000.0
    fun distanceLabel(u: UnitSystem): String = if (u == UnitSystem.IMPERIAL) "mi" else "km"
    fun distance(m: Double, u: UnitSystem): String {
        val v = distanceValue(m, u)
        return "${num(v, if (v < 10) 2 else 1)} ${distanceLabel(u)}"
    }

    /** Distance for a single run or lift: shows feet or metres below roughly a quarter mile / half km. */
    fun distanceShort(m: Double, u: UnitSystem): String =
        if (u == UnitSystem.IMPERIAL) { if (m < 400) height(m, u) else distance(m, u) } else { if (m < 500) height(m, u) else distance(m, u) }

    fun slope(deg: Double): String = "${num(deg, 0)}°"

    /** "2h 15m", "14m", "45s". */
    fun duration(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return when {
            h > 0 -> "${h}h ${m.toString().padStart(2, '0')}m"
            m > 0 -> "${m}m"
            else -> "${s}s"
        }
    }

    /** A clock-style "1:05:09" / "5:09" for the live timer. */
    fun clock(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s) else "%d:%02d".format(Locale.US, m, s)
    }

    /** A lap time to the hundredth of a second: "41.37" or "1:12.37" (no unit; the caller adds " s" where it helps). */
    fun lapTime(ms: Long): String {
        val hundredths = (ms.coerceAtLeast(0) + 5) / 10
        val cs = hundredths % 100
        val sec = (hundredths / 100) % 60
        val min = hundredths / 6000
        return if (min > 0) "%d:%02d.%02d".format(Locale.US, min, sec, cs) else "%d.%02d".format(Locale.US, sec, cs)
    }

    /** How far behind (+) or ahead (-) a lap was: "+0.42 s", "-1.30 s", "0.00 s". */
    fun lapDelta(ms: Long): String {
        val s = Math.abs(ms) / 1000.0
        val sign = if (ms > 0) "+" else if (ms < 0) "-" else ""
        return "$sign%.2f s".format(Locale.US, s)
    }

    fun num(value: Double, decimals: Int): String {
        val nf = NumberFormat.getNumberInstance(Locale.getDefault())
        nf.minimumFractionDigits = decimals
        nf.maximumFractionDigits = decimals
        return nf.format(if (decimals == 0) value.roundToLong().toDouble() else value)
    }
}
