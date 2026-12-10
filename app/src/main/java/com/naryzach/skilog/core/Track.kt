package com.naryzach.skilog.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.math.roundToLong

/**
 * A recorded GPS track in column form. Unknown values are NaN (altitude, speed, accuracy).
 *  - [t] epoch milliseconds, strictly increasing
 *  - [alt] meters above sea level (fused barometer + GPS when the phone has a barometer)
 *  - [speed] ground speed in m/s straight from the GPS chip (Doppler), when available
 *  - [acc] horizontal accuracy in meters
 *
 * Fast laps also record, when the phone can: [bearing] (degrees, direction of travel), [gForce] (the peak total
 * acceleration since the previous fix, in g, so 1.0 is standing still) and [sats] (satellites used for the fix, -1 unknown).
 * Those three are null for an ordinary day.
 */
class Track(
    val t: LongArray,
    val lat: DoubleArray,
    val lon: DoubleArray,
    val alt: DoubleArray,
    val speed: DoubleArray,
    val acc: FloatArray,
    val bearing: FloatArray? = null,
    val gForce: FloatArray? = null,
    val sats: ByteArray? = null,
) {
    init {
        require(t.size == lat.size && t.size == lon.size && t.size == alt.size && t.size == speed.size && t.size == acc.size) { "Track columns differ in length" }
        require((bearing == null || bearing.size == t.size) && (gForce == null || gForce.size == t.size) && (sats == null || sats.size == t.size)) { "Track extra columns differ in length" }
    }

    val size: Int get() = t.size
    val isEmpty: Boolean get() = t.isEmpty()
    val startTime: Long get() = t.firstOrNull() ?: 0L
    val endTime: Long get() = t.lastOrNull() ?: 0L
    val hasExtras: Boolean get() = bearing != null || gForce != null || sats != null

    /** A copy of the points with index in [from, to] (inclusive). */
    fun slice(from: Int, to: Int): Track {
        val a = from.coerceAtLeast(0)
        val b = (to + 1).coerceAtMost(size)
        return Track(
            t.copyOfRange(a, b), lat.copyOfRange(a, b), lon.copyOfRange(a, b), alt.copyOfRange(a, b), speed.copyOfRange(a, b), acc.copyOfRange(a, b),
            bearing?.copyOfRange(a, b), gForce?.copyOfRange(a, b), sats?.copyOfRange(a, b),
        )
    }

    /** Keeps only the points whose time is within [fromMs, toMs]. */
    fun trimmedTo(fromMs: Long, toMs: Long): Track {
        var a = 0
        while (a < size && t[a] < fromMs) a++
        var b = size - 1
        while (b >= a && t[b] > toMs) b--
        return if (a > b) EMPTY else slice(a, b)
    }

    companion object {
        val EMPTY = Track(LongArray(0), DoubleArray(0), DoubleArray(0), DoubleArray(0), DoubleArray(0), FloatArray(0))

        /** Fixes no further apart than this count as the recording running without a break. */
        private const val COVER_GAP_MS = 10_000L

        /**
         * Combines recordings into one strictly increasing track, preserving any fast-lap extras (bearing, G-force,
         * satellites). Where two were recording at the same time, one of them (the one with more speed readings, then more
         * points) supplies the positions and the other only fills its breaks: two receivers a few meters apart, taken turn
         * about, would draw a zigzag and add distance that was never skied.
         */
        fun merge(tracks: List<Track>): Track {
            val nonEmpty = tracks.filter { !it.isEmpty }
            if (nonEmpty.isEmpty()) return EMPTY
            if (nonEmpty.size == 1) return nonEmpty.first()
            return nonEmpty.sortedBy { it.startTime }.reduce(::mergeTwo)
        }

        private fun mergeTwo(a: Track, b: Track): Track {
            val aSpeeds = a.speed.count { !it.isNaN() }
            val bSpeeds = b.speed.count { !it.isNaN() }
            val aIsMain = aSpeeds > bSpeeds || (aSpeeds == bSpeeds && a.size >= b.size)
            val main = if (aIsMain) a else b
            val other = if (aIsMain) b else a
            val out = TrackBuilder(a.size + b.size)
            var i = 0
            var j = 0
            fun brg(tr: Track, k: Int) = tr.bearing?.get(k) ?: Float.NaN
            fun g(tr: Track, k: Int) = tr.gForce?.get(k) ?: Float.NaN
            fun sats(tr: Track, k: Int) = tr.sats?.get(k)?.toInt() ?: -1
            fun addFrom(tr: Track, k: Int) {
                out.add(tr.t[k], tr.lat[k], tr.lon[k], tr.alt[k], tr.speed[k], tr.acc[k], brg(tr, k), g(tr, k), sats(tr, k))
            }
            while (i < main.size && j < other.size) {
                when {
                    main.t[i] < other.t[j] -> { addFrom(main, i); i++ }
                    other.t[j] < main.t[i] -> {
                        // only where the main recording has a break (or has not begun) does the other one count
                        if (i == 0 || main.t[i] - main.t[i - 1] > COVER_GAP_MS) addFrom(other, j)
                        j++
                    }
                    else -> {
                        // the same instant in both: in the middle of the main recording it stays on its own positions,
                        // where one recording hands over to the other the more accurate fix wins
                        val inside = i > 0 && i < main.size - 1 &&
                            main.t[i] - main.t[i - 1] <= COVER_GAP_MS && main.t[i + 1] - main.t[i] <= COVER_GAP_MS
                        val otherBetter = !other.acc[j].isNaN() && (main.acc[i].isNaN() || other.acc[j] < main.acc[i])
                        val useOther = !inside && otherBetter
                        val p = if (useOther) other else main
                        val s = if (useOther) main else other
                        val pi = if (useOther) j else i
                        val si = if (useOther) i else j
                        out.add(
                            p.t[pi], p.lat[pi], p.lon[pi], p.alt[pi], p.speed[pi], p.acc[pi],
                            brg(p, pi).takeUnless { it.isNaN() } ?: brg(s, si),
                            g(p, pi).takeUnless { it.isNaN() } ?: g(s, si),
                            sats(p, pi).takeIf { it >= 0 } ?: sats(s, si),
                        )
                        i++; j++
                    }
                }
            }
            while (i < main.size) { addFrom(main, i); i++ }
            while (j < other.size) { addFrom(other, j); j++ }
            return out.build()
        }
    }
}

/** Grows as fixes arrive; [build] copies out an immutable [Track]. Not thread safe. */
class TrackBuilder(capacity: Int = 4096) {
    private var t = LongArray(capacity)
    private var lat = DoubleArray(capacity)
    private var lon = DoubleArray(capacity)
    private var alt = DoubleArray(capacity)
    private var speed = DoubleArray(capacity)
    private var acc = FloatArray(capacity)

    // allocated the first time a fix brings that detail, then kept in step
    private var bearing: FloatArray? = null
    private var gForce: FloatArray? = null
    private var sats: ByteArray? = null

    var size = 0
        private set

    val lastTime: Long get() = if (size == 0) Long.MIN_VALUE else t[size - 1]

    fun add(
        time: Long, la: Double, lo: Double, altitude: Double = Double.NaN, spd: Double = Double.NaN, accuracy: Float = Float.NaN,
        bearingDeg: Float = Float.NaN, g: Float = Float.NaN, satellites: Int = -1,
    ) {
        if (size > 0 && time <= t[size - 1]) return
        if (size == t.size) grow()
        t[size] = time; lat[size] = la; lon[size] = lo; alt[size] = altitude; speed[size] = spd; acc[size] = accuracy
        if (!bearingDeg.isNaN() && bearing == null) bearing = FloatArray(t.size) { Float.NaN }
        if (!g.isNaN() && gForce == null) gForce = FloatArray(t.size) { Float.NaN }
        if (satellites >= 0 && sats == null) sats = ByteArray(t.size) { -1 }
        bearing?.set(size, bearingDeg)
        gForce?.set(size, g)
        sats?.set(size, satellites.coerceAtMost(127).toByte())
        size++
    }

    private fun grow() {
        val n = t.size * 2
        t = t.copyOf(n); lat = lat.copyOf(n); lon = lon.copyOf(n); alt = alt.copyOf(n); speed = speed.copyOf(n); acc = acc.copyOf(n)
        bearing = bearing?.let { old -> FloatArray(n) { if (it < old.size) old[it] else Float.NaN } }
        gForce = gForce?.let { old -> FloatArray(n) { if (it < old.size) old[it] else Float.NaN } }
        sats = sats?.let { old -> ByteArray(n) { if (it < old.size) old[it] else -1 } }
    }

    fun build(): Track = Track(
        t.copyOf(size), lat.copyOf(size), lon.copyOf(size), alt.copyOf(size), speed.copyOf(size), acc.copyOf(size),
        bearing?.copyOf(size), gForce?.copyOf(size), sats?.copyOf(size),
    )

    companion object {
        fun from(track: Track): TrackBuilder {
            val b = TrackBuilder(maxOf(track.size * 2, 4096))
            for (i in 0 until track.size) {
                b.add(
                    track.t[i], track.lat[i], track.lon[i], track.alt[i], track.speed[i], track.acc[i],
                    track.bearing?.get(i) ?: Float.NaN, track.gForce?.get(i) ?: Float.NaN, track.sats?.get(i)?.toInt() ?: -1,
                )
            }
            return b
        }
    }
}

/**
 * Compact on-disk form of a [Track]: every column is delta / varint coded and the whole thing deflated,
 * which comes to a few bytes per fix (a full day of 1 Hz fixes is a couple of hundred kilobytes).
 *
 * "SKT1" holds the six basic columns. "SKT2" adds a flags number and then whichever of bearing, G-force and satellites the
 * track has; it is only written for days that have them, so ordinary days stay as small as before. Both are read.
 */
object TrackCodec {
    private val MAGIC_1 = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'T'.code.toByte(), '1'.code.toByte())
    private val MAGIC_2 = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'T'.code.toByte(), '2'.code.toByte())
    private const val ALT_NAN = Long.MIN_VALUE / 4

    private const val HAS_BEARING = 1
    private const val HAS_G = 2
    private const val HAS_SATS = 4

    class FormatException(message: String) : Exception(message)

    fun encode(track: Track): ByteArray {
        val raw = ByteArrayOutputStream(track.size * 12 + 16)
        raw.writeVarLong(track.size.toLong())
        var prev = 0L
        for (i in 0 until track.size) { raw.writeZigZag(track.t[i] - prev); prev = track.t[i] }
        prev = 0L
        for (i in 0 until track.size) { val v = (track.lat[i] * 1e7).roundToLong(); raw.writeZigZag(v - prev); prev = v }
        prev = 0L
        for (i in 0 until track.size) { val v = (track.lon[i] * 1e7).roundToLong(); raw.writeZigZag(v - prev); prev = v }
        prev = 0L
        for (i in 0 until track.size) {
            val v = if (track.alt[i].isNaN()) ALT_NAN else (track.alt[i] * 100).roundToLong()
            raw.writeZigZag(v - prev); prev = v
        }
        for (i in 0 until track.size) raw.writeVarLong(if (track.speed[i].isNaN()) 0L else (track.speed[i] * 100).roundToLong() + 1)
        for (i in 0 until track.size) raw.writeVarLong(if (track.acc[i].isNaN()) 0L else (track.acc[i] * 10).roundToLong() + 1)

        val bearing = track.bearing?.takeIf { col -> col.any { !it.isNaN() } }
        val g = track.gForce?.takeIf { col -> col.any { !it.isNaN() } }
        val sats = track.sats?.takeIf { col -> col.any { it >= 0 } }
        val extras = bearing != null || g != null || sats != null
        if (extras) {
            raw.writeVarLong(((if (bearing != null) HAS_BEARING else 0) or (if (g != null) HAS_G else 0) or (if (sats != null) HAS_SATS else 0)).toLong())
            if (bearing != null) for (v in bearing) raw.writeVarLong(if (v.isNaN()) 0L else (v * 10).roundToLong() + 1)
            if (g != null) for (v in g) raw.writeVarLong(if (v.isNaN()) 0L else (v * 100).roundToLong() + 1)
            if (sats != null) for (v in sats) raw.writeVarLong(v.toLong() + 1)
        }

        val out = ByteArrayOutputStream(raw.size() / 2 + 16)
        out.write(if (extras) MAGIC_2 else MAGIC_1)
        DeflaterOutputStream(out, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(raw.toByteArray()) }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Track {
        if (!isTrack(bytes)) throw FormatException("Not a SkiLog track")
        val version2 = bytes[3] == MAGIC_2[3]
        val input = InflaterInputStream(ByteArrayInputStream(bytes, 4, bytes.size - 4)).buffered()
        val n = input.readVarLong().toInt()
        if (n < 0 || n > 20_000_000) throw FormatException("Track looks corrupted")
        val t = LongArray(n); val lat = DoubleArray(n); val lon = DoubleArray(n); val alt = DoubleArray(n); val spd = DoubleArray(n); val acc = FloatArray(n)
        var prev = 0L
        for (i in 0 until n) { prev += input.readZigZag(); t[i] = prev }
        prev = 0L
        for (i in 0 until n) { prev += input.readZigZag(); lat[i] = prev / 1e7 }
        prev = 0L
        for (i in 0 until n) { prev += input.readZigZag(); lon[i] = prev / 1e7 }
        prev = 0L
        for (i in 0 until n) { prev += input.readZigZag(); alt[i] = if (prev == ALT_NAN) Double.NaN else prev / 100.0 }
        for (i in 0 until n) { val v = input.readVarLong(); spd[i] = if (v == 0L) Double.NaN else (v - 1) / 100.0 }
        for (i in 0 until n) { val v = input.readVarLong(); acc[i] = if (v == 0L) Float.NaN else (v - 1) / 10f }
        var bearing: FloatArray? = null
        var g: FloatArray? = null
        var sats: ByteArray? = null
        if (version2) {
            val flags = input.readVarLong().toInt()
            if (flags and HAS_BEARING != 0) bearing = FloatArray(n) { val v = input.readVarLong(); if (v == 0L) Float.NaN else (v - 1) / 10f }
            if (flags and HAS_G != 0) g = FloatArray(n) { val v = input.readVarLong(); if (v == 0L) Float.NaN else (v - 1) / 100f }
            if (flags and HAS_SATS != 0) sats = ByteArray(n) { (input.readVarLong() - 1).toInt().coerceIn(-1, 127).toByte() }
        }
        return Track(t, lat, lon, alt, spd, acc, bearing, g, sats)
    }

    fun isTrack(bytes: ByteArray): Boolean =
        bytes.size >= 4 && (bytes.copyOfRange(0, 4).contentEquals(MAGIC_1) || bytes.copyOfRange(0, 4).contentEquals(MAGIC_2))

    private fun OutputStream.writeVarLong(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) { write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7 }
        write(v.toInt())
    }

    private fun OutputStream.writeZigZag(value: Long) = writeVarLong((value shl 1) xor (value shr 63))

    private fun InputStream.readVarLong(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = read()
            if (b < 0) throw FormatException("Track ended early")
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw FormatException("Bad number in track")
        }
    }

    private fun InputStream.readZigZag(): Long {
        val v = readVarLong()
        return (v ushr 1) xor -(v and 1)
    }
}
