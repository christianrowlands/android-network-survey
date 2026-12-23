package com.craxiom.networksurvey.survey.engine

import com.craxiom.networksurvey.logging.db.SurveyedPointDetails
import com.craxiom.networksurvey.logging.db.SurveyedPointGate
import com.craxiom.networksurvey.logging.db.SurveyedPointLocation
import com.craxiom.networksurvey.logging.db.SurveyedPointStore
import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity
import com.craxiom.networksurvey.model.CellularRecordWrapper
import com.craxiom.networksurvey.util.SignalBuckets

/**
 * Where surveys have been since the survey service started, whatever they record and wherever they
 * send it. The stored survey points only cover NS Analytics and the community databases; this
 * covers a survey that only writes log files or streams.
 *
 * Kept in memory only, and across a Stop and Start so one drive stays one trail. Thread safe.
 *
 * @param maxPoints The oldest points are dropped past this many (at least 350 km of driving).
 */
class SurveyTrail(private val maxPoints: Int = MAX_POINTS, private val clock: () -> Long = System::currentTimeMillis) {

    /**
     * @property signalBucket A cellular [SignalBuckets] value, or [SignalBuckets.UNKNOWN].
     * @property timeMs       When the phone was there, in epoch milliseconds.
     */
    data class Point(val latitude: Double, val longitude: Double, val signalBucket: Int, val timeMs: Long)

    private val gate = SurveyedPointGate()
    private val points = ArrayDeque<Point>()
    private var seenClearGeneration = SurveyedPointStore.clearGeneration

    /** Adds the batch's place, colored by the serving cell's signal. */
    fun onCellular(batch: List<CellularRecordWrapper>) =
        add(SurveyedPointEntity.OBSERVED_CELLULAR, SurveyedPointLocation.fromCellular(batch)) {
            SurveyedPointDetails.fromCellular(batch).signalBucket
        }

    /** Adds the place of any other kind of record, with no signal: the trail's colors mean cellular. */
    fun onOther(location: SurveyedPointLocation?) = add(KIND_OTHER, location) { SignalBuckets.UNKNOWN }

    /** @return The most recent [limit] points inside the box, oldest first. */
    @Synchronized
    fun pointsIn(south: Double, west: Double, north: Double, east: Double, limit: Int): List<Point> {
        dropIfCleared()
        return points.filter { it.latitude in south..north && it.longitude in west..east }.takeLast(limit)
    }

    @Synchronized
    private fun add(kind: Int, location: SurveyedPointLocation?, signalBucket: () -> Int) {
        dropIfCleared()
        if (location == null) return
        if (!gate.shouldRecord(kind, location.latitude, location.longitude, location.accuracy, location.speedMps)) return
        if (points.size >= maxPoints) points.removeFirst()
        points.addLast(Point(location.latitude, location.longitude, signalBucket(), clock()))
    }

    /** Clearing the survey points in Settings clears this too. */
    private fun dropIfCleared() {
        val generation = SurveyedPointStore.clearGeneration
        if (seenClearGeneration == generation) return
        seenClearGeneration = generation
        points.clear()
        gate.reset()
    }

    private companion object {
        const val MAX_POINTS = 20_000
        const val KIND_OTHER = 0
    }
}
