package com.ryang.skilog.core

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
 *  - [alt] metres above sea level (fused barometer + GPS when the phone has a barometer)
 *  - [speed] ground speed in m/s straight from the GPS chip (Doppler), when available
 *  - [acc] horizontal accuracy in metres
 */
class Track(
    val t: LongArray,
    val lat: DoubleArray,
    val lon: DoubleArray,
    val alt: DoubleArray,
    val speed: DoubleArray,
    val acc: FloatArray,
) {
    init {
        require(t.size == lat.size && t.size == lon.size && t.size == alt.size && t.size == speed.size && t.size == acc.size) { "Track columns differ in length" }
    }

    val size: Int get() = t.size
    val isEmpty: Boolean get() = t.isEmpty()
    val startTime: Long get() = t.firstOrNull() ?: 0L
    val endTime: Long get() = t.lastOrNull() ?: 0L

    /** A copy of the points with index in [from, to] (inclusive). */
    fun slice(from: Int, to: Int): Track {
        val a = from.coerceAtLeast(0)
        val b = (to + 1).coerceAtMost(size)
        return Track(t.copyOfRange(a, b), lat.copyOfRange(a, b), lon.copyOfRange(a, b), alt.copyOfRange(a, b), speed.copyOfRange(a, b), acc.copyOfRange(a, b))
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
    var size = 0
        private set

    val lastTime: Long get() = if (size == 0) Long.MIN_VALUE else t[size - 1]

    fun add(time: Long, la: Double, lo: Double, altitude: Double = Double.NaN, spd: Double = Double.NaN, accuracy: Float = Float.NaN) {
        if (size > 0 && time <= t[size - 1]) return
        if (size == t.size) grow()
        t[size] = time; lat[size] = la; lon[size] = lo; alt[size] = altitude; speed[size] = spd; acc[size] = accuracy
        size++
    }

    private fun grow() {
        val n = t.size * 2
        t = t.copyOf(n); lat = lat.copyOf(n); lon = lon.copyOf(n); alt = alt.copyOf(n); speed = speed.copyOf(n); acc = acc.copyOf(n)
    }

    fun build(): Track = Track(t.copyOf(size), lat.copyOf(size), lon.copyOf(size), alt.copyOf(size), speed.copyOf(size), acc.copyOf(size))

    companion object {
        fun from(track: Track): TrackBuilder {
            val b = TrackBuilder(maxOf(track.size * 2, 4096))
            for (i in 0 until track.size) b.add(track.t[i], track.lat[i], track.lon[i], track.alt[i], track.speed[i], track.acc[i])
            return b
        }
    }
}

/**
 * Compact on-disk form of a [Track]: every column is delta / varint coded and the whole thing deflated,
 * which comes to a few bytes per fix (a full day of 1 Hz fixes is a couple of hundred kilobytes).
 */
object TrackCodec {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'T'.code.toByte(), '1'.code.toByte())
    private const val ALT_NAN = Long.MIN_VALUE / 4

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

        val out = ByteArrayOutputStream(raw.size() / 2 + 16)
        out.write(MAGIC)
        DeflaterOutputStream(out, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(raw.toByteArray()) }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Track {
        if (bytes.size < 4 || !bytes.copyOfRange(0, 4).contentEquals(MAGIC)) throw FormatException("Not a SkiLog track")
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
        return Track(t, lat, lon, alt, spd, acc)
    }

    fun isTrack(bytes: ByteArray): Boolean = bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(MAGIC)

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
