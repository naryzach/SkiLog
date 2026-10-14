package com.naryzach.skilog.tracking

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * Phone GPS altitude wanders by 10 m or more, which is enough to confuse a 20 m run, but a barometer is steady to
 * a few tenths of a metre. This follows the barometer for every change in height and lets GPS slowly pull the whole
 * curve to the right absolute altitude (and absorb weather drift in air pressure). Without a barometer it simply
 * passes the GPS altitude through, and the segmenter does the smoothing.
 */
class AltitudeFuser {
    private var offset = Double.NaN
    private var firstT = 0L
    private var lastT = 0L

    /** When the barometer and GPS keep disagreeing wildly the barometer is stuck or broken: GPS alone is used until then. */
    private val resyncs = ArrayDeque<Long>()
    private var distrustUntil = 0L

    /** True while the barometer is being ignored because it contradicts the GPS. */
    val barometerIgnored: Boolean get() = distrustUntil > lastSeen
    private var lastSeen = 0L

    fun reset() { offset = Double.NaN; resyncs.clear(); distrustUntil = 0L; lastSeen = 0L }

    /**
     * @param pressureHpa the latest barometer reading, or NaN when there is none (or it is stale)
     * @param gpsAlt altitude from the GPS in metres above sea level, NaN when unknown
     * @param gpsVerticalAccuracy the GPS's own estimate of its altitude error, NaN when unknown
     * @return altitude in metres, NaN when nothing is known yet
     */
    fun fuse(timeMs: Long, pressureHpa: Float, gpsAlt: Double, gpsVerticalAccuracy: Float): Double {
        lastSeen = timeMs
        if (pressureHpa.isNaN() || pressureHpa < 300f || pressureHpa > 1100f) return gpsAlt
        if (timeMs < distrustUntil) return gpsAlt
        val baro = altitudeFromPressure(pressureHpa.toDouble())
        if (!gpsAlt.isNaN() && (gpsVerticalAccuracy.isNaN() || gpsVerticalAccuracy <= 25f)) {
            val diff = gpsAlt - baro
            if (offset.isNaN()) {
                offset = diff; firstT = timeMs; lastT = timeMs
            } else if (abs(diff - offset) > DISAGREE_M) {
                // Weather and GPS noise never add up to this much, so one of the two is wrong. Take GPS's word, and if it keeps
                // happening stop believing the barometer for a while.
                offset = diff; lastT = timeMs
                resyncs.addLast(timeMs)
                while (resyncs.isNotEmpty() && timeMs - resyncs.first() > 10 * 60_000L) resyncs.removeFirst()
                if (resyncs.size >= 3) { distrustUntil = timeMs + 30 * 60_000L; resyncs.clear(); return gpsAlt }
            } else {
                val dt = ((timeMs - lastT) / 1000.0).coerceIn(0.0, 30.0)
                lastT = timeMs
                // trust GPS more at the start, less and less as the day goes on
                val tau = (30.0 + (timeMs - firstT) / 1000.0 * 0.5).coerceAtMost(600.0)
                offset += (1 - exp(-dt / tau)) * (diff - offset)
            }
        }
        return if (offset.isNaN()) Double.NaN else baro + offset
    }

    companion object {
        /** The standard-atmosphere formula Android's SensorManager.getAltitude uses (reference 1013.25 hPa). */
        fun altitudeFromPressure(hPa: Double): Double = 44330.0 * (1.0 - (hPa / 1013.25).pow(1.0 / 5.255))

        /** Barometer and GPS altitude differing from their running offset by more than this means one of them is broken. */
        private const val DISAGREE_M = 45.0
    }
}
