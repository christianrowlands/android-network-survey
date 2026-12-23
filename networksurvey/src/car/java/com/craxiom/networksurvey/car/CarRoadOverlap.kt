package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.util.SignalBuckets
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Finds the roads a drive covered more than once, so each is drawn once: the newest pass stays and
 * the older ones go. Two passes are the same road when they are close, run in the same or the
 * opposite direction, and are far apart along the drive. A crossing road runs in another direction,
 * so both stay whole.
 *
 * @param lines   The drive's lines, oldest first.
 * @param buckets The color of each vertex, one array per line. Where the newest pass has no reading
 *                but an older one did, the older color is copied over: no reading says nothing new.
 */
class CarRoadOverlap(private val lines: List<List<CarVertex>>, private val buckets: List<IntArray>) {
    private val size = lines.sumOf { it.size }
    private val x = DoubleArray(size)
    private val y = DoubleArray(size)
    private val heading = DoubleArray(size)

    /** Meters since the start of the drive, straight across the gaps between lines. */
    private val along = DoubleArray(size)
    private val colors = IntArray(size)

    /** A newer pass covers this vertex, or at least runs beside it. */
    private val covered = BooleanArray(size)
    private val beside = BooleanArray(size)

    /** @return Which vertices to draw, one array per line. Updates the colors it was given. */
    fun drawn(): List<BooleanArray> {
        if (size == 0) return lines.map { BooleanArray(it.size) }
        measure()
        compare()
        var start = 0
        return lines.mapIndexed { index, line ->
            dropShortRuns(start, start + line.size)
            BooleanArray(line.size) { !covered[start + it] }.also {
                colors.copyInto(buckets[index], 0, start, start + line.size)
                start += line.size
            }
        }
    }

    private fun measure() {
        val origin = lines.first { it.isNotEmpty() }.first()
        val metersPerLongitude = METERS_PER_DEGREE * cos(Math.toRadians(origin.latitude))
        var start = 0
        lines.forEachIndexed { index, line ->
            line.forEachIndexed { offset, vertex ->
                x[start + offset] = (vertex.longitude - origin.longitude) * metersPerLongitude
                y[start + offset] = (vertex.latitude - origin.latitude) * METERS_PER_DEGREE
                colors[start + offset] = buckets[index][offset]
            }
            for (i in start until start + line.size) {
                val before = maxOf(i - 1, start)
                val after = minOf(i + 1, start + line.size - 1)
                heading[i] = atan2(y[after] - y[before], x[after] - x[before])
                if (i > 0) along[i] = along[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1])
            }
            start += line.size
        }
    }

    /** Compares every vertex with the newer ones around it, newest first. */
    private fun compare() {
        val newer = HashMap<Long, ArrayList<Int>>()
        for (i in size - 1 downTo 0) {
            val column = floor(x[i] / BESIDE_METERS).toLong()
            val row = floor(y[i] / BESIDE_METERS).toLong()
            for (nearColumn in column - 1..column + 1) for (nearRow in row - 1..row + 1) {
                newer[cell(nearColumn, nearRow)]?.forEach { compare(i, it) }
            }
            newer.getOrPut(cell(column, row)) { ArrayList() } += i
        }
    }

    private fun compare(older: Int, newer: Int) {
        if (along[newer] - along[older] <= APART_METERS || !isParallel(older, newer)) return
        val meters = hypot(x[older] - x[newer], y[older] - y[newer])
        if (meters < BESIDE_METERS) beside[older] = true
        if (meters >= SAME_ROAD_METERS) return
        covered[older] = true
        if (colors[newer] == SignalBuckets.UNKNOWN) colors[newer] = colors[older]
    }

    private fun isParallel(a: Int, b: Int): Boolean {
        val turn = abs(heading[a] - heading[b]) % PI
        return minOf(turn, PI - turn) < PARALLEL_RADIANS
    }

    /**
     * Position errors leave short pieces of an older pass between covered ones: drops those too. A
     * short road between two covered ones stays, since no newer pass runs beside it.
     */
    private fun dropShortRuns(start: Int, end: Int) {
        var first = start
        while (first < end) {
            if (covered[first]) {
                first++
                continue
            }
            var next = first
            while (next < end && !covered[next]) next++
            val between = first > start && next < end
            val leftover = next - first <= CORNER_VERTICES || (first until next).count { beside[it] } * 2 >= next - first
            if (between && along[next] - along[first - 1] < SHORT_RUN_METERS && leftover) covered.fill(true, first, next)
            first = next
        }
    }

    private fun cell(column: Long, row: Long): Long = column * CELLS_PER_COLUMN + row

    private companion object {
        const val METERS_PER_DEGREE = 111_320.0
        const val CELLS_PER_COLUMN = 10_000_000L

        /** Two passes of one road: a lane or two apart, plus the error of both positions. */
        const val SAME_ROAD_METERS = 25.0
        const val BESIDE_METERS = 50.0

        /** Nearer than this along the drive is the same pass, however sharp the turn. */
        const val APART_METERS = 45.0
        const val PARALLEL_RADIANS = PI / 6
        const val SHORT_RUN_METERS = 110.0

        /** Two passes cut a corner differently, so a vertex or two there match nothing. */
        const val CORNER_VERTICES = 2
    }
}
