package com.naryzach.skilog.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Builds a believable ski day, one fix per second, with GPS-style noise, so the segmenter can be tested without a phone.
 * Positions are metres east/north of a start point; altitude is metres.
 */
class SimDay(
    seed: Long = 7,
    private val positionNoise: Double = 2.0,
    /** 1 m for a barometer-fused altitude, ~4 m for a GPS-only one. */
    private val altNoise: Double = 0.8,
    private val speedNoise: Double = 0.12,
    private val withSpeed: Boolean = true,
    private val withAltitude: Boolean = true,
    /** Report this speed on every fix whatever the movement: what a mock-location app or a broken chip does. */
    private val fixedSpeed: Double? = null,
    private val originLat: Double = 46.9278,
    private val originLon: Double = -121.4820,
    startTime: Long = 1_800_000_000_000L,
) {
    private val rnd = Random(seed)
    private val builder = TrackBuilder()
    var t = startTime
        private set
    var x = 0.0
        private set
    var y = 0.0
        private set
    var z = 1300.0
        private set
    private var heading = 0.5 // radians, direction of travel for lifts

    /** The altitude the day began at, handy for asserting. */
    val baseAlt = z

    private fun noise(sd: Double) = rnd.nextGaussian() * sd

    private fun emit(speed: Double) {
        val lat = originLat + (y + noise(positionNoise)) / Geo.METRES_PER_DEGREE_LAT
        val lon = originLon + (x + noise(positionNoise)) / Geo.metresPerDegreeLon(originLat)
        val alt = if (withAltitude) z + noise(altNoise) else Double.NaN
        val spd = if (fixedSpeed != null) fixedSpeed else if (withSpeed) (speed + noise(speedNoise)).coerceAtLeast(0.0) else Double.NaN
        builder.add(t, lat, lon, alt, spd, 5f)
        t += 1000
    }

    /** Standing still (queueing, lunch, waiting for friends). */
    fun rest(seconds: Int): SimDay { repeat(seconds) { emit(0.0) }; return this }

    /** Standing still indoors: now and then the GPS jumps or reports a burst of speed that is not real. */
    fun restWithSpikes(seconds: Int, every: Int = 12): SimDay {
        repeat(seconds) {
            if (it % every == every - 1) {
                val jump = 6.0 + rnd.nextDouble() * 20.0
                x += jump; y -= jump * 0.5
                emit(5.0 + rnd.nextDouble() * 4.0)
                x -= jump; y += jump * 0.5
            } else emit(0.0)
        }
        return this
    }

    /** Shuffling along in a lift queue. */
    fun queue(seconds: Int): SimDay {
        repeat(seconds) {
            val moving = (it / 6) % 2 == 0
            if (moving) { x += cos(heading) * 0.8; y += sin(heading) * 0.8 }
            emit(if (moving) 0.9 else 0.0)
        }
        return this
    }

    /** A lift: straight, steady, climbing [rise] metres at [speed] m/s along the ground. */
    fun lift(rise: Double, speed: Double = 3.0, pitch: Double = 0.38): SimDay {
        val horizontal = rise / pitch
        val steps = (sqrt(horizontal * horizontal + rise * rise) / speed).toInt().coerceAtLeast(1)
        val dxy = horizontal / steps
        val dz = rise / steps
        repeat(steps) { x += cos(heading) * dxy; y += sin(heading) * dxy; z += dz; emit(dxy) }
        return this
    }

    /** Skiing down [drop] metres with turns, speed varying around [avgSpeed]. */
    fun run(drop: Double, avgSpeed: Double = 9.0, slopeDeg: Double = 15.0, weave: Double = 25.0): SimDay {
        val slope = Math.tan(Math.toRadians(slopeDeg))
        val horizontalTotal = drop / slope
        var travelled = 0.0
        var phase = 0.0
        val h0 = heading + PI // runs head back the way lifts came
        val startX = x
        val startY = y
        val startZ = z
        var speed = 2.0
        while (travelled < horizontalTotal) {
            // real skiers surge, scrub and stop: their speed varies by a third or more of its average
            val target = avgSpeed * (1.0 + 0.45 * sin(phase / 3.0) + 0.3 * sin(phase / 1.1 + 1.3) + noise(0.12)).coerceAtLeast(0.15)
            speed += (target - speed).coerceIn(-2.5, 2.5)
            val step = speed.coerceAtLeast(1.0)
            travelled = (travelled + step).coerceAtMost(horizontalTotal)
            val along = travelled
            val lateral = weave * sin(along / 40.0)
            val px = x
            val py = y
            x = startX + cos(h0) * along - sin(h0) * lateral
            y = startY + sin(h0) * along + cos(h0) * lateral
            z = startZ - along * slope
            phase += 1.0
            // the GPS reports how fast you actually moved over the ground, weaving included
            emit(sqrt((x - px) * (x - px) + (y - py) * (y - py)))
        }
        return this
    }

    /** Moving along the flat at a steady pace (a cat track, a walk to the car). */
    fun flat(seconds: Int, speed: Double = 3.0): SimDay {
        repeat(seconds) { x += cos(heading) * speed; y += sin(heading) * speed; emit(speed) }
        return this
    }

    /** Climbing under your own power. */
    fun hike(rise: Double, speed: Double = 0.6, pitch: Double = 0.25): SimDay = lift(rise, speed, pitch)

    /** Rides a gondola back down: steady, straight. */
    fun gondolaDown(drop: Double, speed: Double = 5.0, pitch: Double = 0.4): SimDay {
        val horizontal = drop / pitch
        val steps = (sqrt(horizontal * horizontal + drop * drop) / speed).toInt().coerceAtLeast(1)
        val dxy = horizontal / steps
        repeat(steps) { x -= cos(heading) * dxy; y -= sin(heading) * dxy; z -= drop / steps; emit(dxy) }
        return this
    }

    fun teleportFix(): SimDay {
        // one wild fix 50 km away
        builder.add(t, originLat + 0.45, originLon + 0.3, z, 2.0, 5f)
        t += 1000
        return this
    }

    fun track(): Track = builder.build()

    /** One lap: queue, lift [rise], a short rest at the top, then run [rise] back down. */
    fun lap(rise: Double = 300.0, runSpeed: Double = 9.0): SimDay =
        queue(40).lift(rise).rest(25).run(rise, avgSpeed = runSpeed).rest(15)
}
