package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.survey.engine.SurveyTrail
import kotlin.math.roundToInt

/**
 * The surveyed roads of this drive only: what [CarDriveLine] saw, plus what the survey's own trail
 * has from before the car connected and from while the connection was lost.
 *
 * @property startMs When the drive started.
 * @property lines   The surveyed stretches, oldest first. Between two of them nothing was surveyed.
 */
class CarDrive private constructor(val startMs: Long, val lines: List<List<CarVertex>>) {

    /** One span of the car, or one point of the trail. */
    private class Piece(
        val startMs: Long, val endMs: Long, val segment: Int, val vertices: List<CarVertex>, val fromCar: Boolean,
    )

    companion object {
        /** This long without surveying, and the next survey is another drive. */
        private const val NEW_DRIVE_MS = 10 * 60_000L

        /** A phone that stays within this for [NEW_DRIVE_MS] was parked: its position wanders. */
        private const val PARKED_METERS = 60.0

        /** Trail points can be far apart in time only because the car stood still between them. */
        private const val SAME_PLACE_METERS = 100.0

        /**
         * @param trail  Every point of the survey's trail.
         * @param inZone True for a place in a privacy zone.
         * @return The drive, or null when nothing was surveyed in it.
         */
        fun of(seen: CarDriveLine.Snapshot, trail: List<SurveyTrail.Point>, inZone: (Double, Double) -> Boolean): CarDrive? {
            if (seen.spans.isEmpty()) return null
            // The car is still on its way there, so its own next position tells where the road goes
            val carEndMs = seen.watched.lastOrNull()?.last ?: 0
            val ahead = carEndMs + 1..carEndMs + CarDriveLine.LOST_MS
            val pieces = (seen.spans.map { Piece(it.startMs, it.endMs, it.trailSegment, it.vertices, fromCar = true) } +
                    trail.filter { point -> point.timeMs !in ahead && seen.watched.none { point.timeMs in it } }.map { it.toPiece() })
                .sortedBy { it.startMs }
            val anchor = pieces.indexOfLast { it.fromCar }
            val first = firstOfDrive(pieces, anchor)
            var last = anchor
            while (last < pieces.lastIndex && pieces[last + 1].startMs - pieces[last].endMs < NEW_DRIVE_MS) last++
            if (seen.connectedMs - pieces[last].endMs >= NEW_DRIVE_MS) return null
            return CarDrive(pieces[first].startMs, outsideZones(join(pieces.subList(first, last + 1)), inZone))
        }

        private fun SurveyTrail.Point.toPiece() =
            Piece(timeMs, timeMs, segment, listOf(CarVertex(latitude, longitude, timeMs)), fromCar = false)

        /** Cuts privacy zones out of [lines], also one that the way between two positions leads through. */
        private fun outsideZones(lines: List<List<CarVertex>>, inZone: (Double, Double) -> Boolean): List<List<CarVertex>> =
            lines.flatMap { line ->
                val outside = ArrayList<ArrayList<CarVertex>>()
                var inside = true
                for (vertex in line) {
                    val wasInside = inside
                    inside = inZone(vertex.latitude, vertex.longitude)
                    if (inside) continue
                    if (wasInside) outside += ArrayList<CarVertex>()
                    outside.last() += vertex
                }
                outside
            }

        private fun firstOfDrive(pieces: List<Piece>, anchor: Int): Int {
            var first = anchor
            while (first > 0 && pieces[first].startMs - pieces[first - 1].endMs < NEW_DRIVE_MS && !isParked(pieces, first - 1)) first--
            return first
        }

        /** True when the trail stayed around the point at [index] for a whole [NEW_DRIVE_MS] before it. */
        private fun isParked(pieces: List<Piece>, index: Int): Boolean {
            val here = pieces[index]
            for (earlier in index - 1 downTo 0) {
                val piece = pieces[earlier]
                if (here.fromCar || piece.fromCar || piece.vertices.first().metersTo(here.vertices.first()) > PARKED_METERS) return false
                if (here.startMs - piece.startMs >= NEW_DRIVE_MS) return true
            }
            return false
        }

        private fun join(pieces: List<Piece>): List<List<CarVertex>> {
            val lines = ArrayList<ArrayList<CarVertex>>()
            var previous: Piece? = null
            for (piece in pieces) {
                if (piece.vertices.isEmpty()) continue
                if (previous == null || !isJoined(previous, piece)) lines += ArrayList<CarVertex>()
                piece.vertices.forEach { extend(lines.last(), it) }
                previous = piece
            }
            return lines
        }

        private fun isJoined(from: Piece, to: Piece): Boolean {
            if (from.fromCar && to.fromCar || from.segment != to.segment) return false
            val meters = from.vertices.last().metersTo(to.vertices.first())
            return meters <= SAME_PLACE_METERS ||
                    meters <= CarDriveLine.LOST_METERS && to.startMs - from.endMs <= CarDriveLine.LOST_MS
        }

        /** Adds [next], with more vertices on the way to it at high speed, so two passes can be compared. */
        private fun extend(line: MutableList<CarVertex>, next: CarVertex) {
            val from = line.lastOrNull()
            if (from == null) {
                line += next
                return
            }
            val meters = from.metersTo(next)
            if (meters < CarDriveLine.VERTEX_METERS) return
            val steps = (meters / CarDriveLine.VERTEX_METERS).roundToInt()
            for (step in 1..steps) {
                val part = step.toDouble() / steps
                line += CarVertex(
                    from.latitude + (next.latitude - from.latitude) * part,
                    from.longitude + (next.longitude - from.longitude) * part,
                    from.timeMs + ((next.timeMs - from.timeMs) * part).toLong()
                )
            }
        }
    }
}
