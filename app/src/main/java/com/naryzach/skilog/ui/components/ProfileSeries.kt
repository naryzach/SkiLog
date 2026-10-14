package com.naryzach.skilog.ui.components

import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.Track
import kotlin.math.max

/** A track boiled down to a few hundred points for drawing: altitude or speed against time. */
class ProfileSeries(
    /** Epoch milliseconds of each point. */
    val times: LongArray,
    /** In the chart's own unit (feet, m/s ...) as given when it was built. */
    val values: DoubleArray,
) {
    val size: Int get() = times.size
}

object Profiles {
    /** Averages the track into at most [maxPoints] buckets and applies [convert] (metres to feet, say) to each value. */
    private fun bucket(track: Track, maxPoints: Int, value: (Int) -> Double, convert: (Double) -> Double): ProfileSeries {
        val n = track.size
        if (n == 0) return ProfileSeries(LongArray(0), DoubleArray(0))
        val stride = max(1, (n + maxPoints - 1) / maxPoints)
        val count = (n + stride - 1) / stride
        val times = LongArray(count)
        val values = DoubleArray(count)
        for (k in 0 until count) {
            val from = k * stride
            val to = minOf(n, from + stride)
            var sumT = 0.0; var sumV = 0.0; var c = 0
            for (i in from until to) {
                val v = value(i)
                if (v.isNaN()) continue
                sumT += track.t[i]; sumV += v; c++
            }
            times[k] = if (c > 0) (sumT / c).toLong() else track.t[from]
            values[k] = if (c > 0) convert(sumV / c) else if (k > 0) values[k - 1] else 0.0
        }
        return ProfileSeries(times, values)
    }

    fun altitude(track: Track, maxPoints: Int = 500, convert: (Double) -> Double): ProfileSeries =
        bucket(track, maxPoints, { track.alt[it] }, convert)

    /** Ground speed in m/s at every fix: the GPS chip's own figure when there is one, otherwise worked out from positions. NaN when unknown. */
    fun rawSpeeds(track: Track): DoubleArray = DoubleArray(track.size) { i ->
        when {
            !track.speed[i].isNaN() -> track.speed[i]
            i == 0 -> Double.NaN
            else -> {
                val dt = (track.t[i] - track.t[i - 1]) / 1000.0
                if (dt <= 0 || dt > 10) Double.NaN else Geo.distance(track.lat[i - 1], track.lon[i - 1], track.lat[i], track.lon[i]) / dt
            }
        }
    }

    fun speed(track: Track, maxPoints: Int = 500, convert: (Double) -> Double): ProfileSeries {
        val raw = rawSpeeds(track)
        return bucket(track, maxPoints, { raw[it] }, convert)
    }
}
