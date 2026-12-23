package com.craxiom.networksurvey.survey.engine

import com.craxiom.messaging.BluetoothRecord
import com.craxiom.messaging.GnssRecord
import com.craxiom.networksurvey.logging.db.SurveyedPointDetails
import com.craxiom.networksurvey.logging.db.SurveyedPointGate
import com.craxiom.networksurvey.logging.db.SurveyedPointLocation
import com.craxiom.networksurvey.logging.db.SurveyedPointStore
import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity
import com.craxiom.networksurvey.model.CellularRecordWrapper
import com.craxiom.networksurvey.model.WifiRecordWrapper
import com.craxiom.networksurvey.util.SignalBuckets
import java.util.concurrent.atomic.AtomicInteger

/**
 * Where surveys have been since the survey service started, whatever they record and wherever they
 * send it, with the signal of each kind of record at each place. The stored survey points only
 * cover NS Analytics and the community databases; this covers a survey that only writes log files
 * or streams.
 *
 * Kept in memory only, and across a Stop and Start; [Point.segment] tells the parts apart. Thread safe.
 *
 * @param maxPoints The oldest points are dropped past this many. Each kind of record adds its own.
 */
class SurveyTrail(private val maxPoints: Int = MAX_POINTS, private val clock: () -> Long = System::currentTimeMillis) {

    /**
     * @property signalBucket A [SignalBuckets] value: the serving cell's signal, or that of the
     *                        strongest Wi-Fi network or Bluetooth device.
     * @property timeMs       When the phone got there, in epoch milliseconds.
     * @property kind         A `SurveyedPointEntity.OBSERVED_` value, or [KIND_GNSS].
     * @property segment      Changes when a survey starts or is paused, so points with different
     *                        values were never one uninterrupted survey.
     * @property lastHeardMs  When a signal of this [kind] was last heard before the phone moved on.
     */
    data class Point(
        val latitude: Double,
        val longitude: Double,
        val signalBucket: Int,
        val timeMs: Long,
        val kind: Int = SurveyedPointEntity.OBSERVED_CELLULAR,
        val segment: Int = 0,
        val lastHeardMs: Long = timeMs,
    )

    private val gate = SurveyedPointGate()
    private val points = ArrayDeque<Point>()
    private var seenClearGeneration = SurveyedPointStore.clearGeneration

    /** The segment that points added now belong to. */
    @Volatile
    var segment = segments.incrementAndGet()
        private set

    /** Starts a new segment, whose first point is kept wherever the phone is. */
    @Synchronized
    fun startSegment() {
        segment = segments.incrementAndGet()
        gate.reset()
    }

    fun onCellular(batch: List<CellularRecordWrapper>) =
        add(SurveyedPointEntity.OBSERVED_CELLULAR, SurveyedPointLocation.fromCellular(batch)) {
            SurveyedPointDetails.fromCellular(batch).signalBucket
        }

    fun onWifi(batch: List<WifiRecordWrapper>) =
        add(SurveyedPointEntity.OBSERVED_WIFI, SurveyedPointLocation.fromWifi(batch)) {
            SurveyedPointDetails.fromWifi(batch).signalBucket
        }

    fun onBluetooth(batch: List<BluetoothRecord>) =
        add(SurveyedPointEntity.OBSERVED_BLUETOOTH, SurveyedPointLocation.fromBluetooth(batch)) {
            // A missing signal strength reads as 0, which would beat every real one
            SurveyedPointDetails.fromBluetooth(batch.filter { it.data.hasSignalStrength() }).signalBucket
        }

    fun onGnss(record: GnssRecord) =
        add(KIND_GNSS, SurveyedPointLocation.fromGnss(record)) { SignalBuckets.UNKNOWN }

    /** @return A copy of every point, oldest first. */
    @Synchronized
    fun points(): List<Point> {
        dropIfCleared()
        return points.toList()
    }

    @Synchronized
    private fun add(kind: Int, location: SurveyedPointLocation?, signalBucket: () -> Int) {
        dropIfCleared()
        if (location == null) return
        when (gate.check(kind, location.latitude, location.longitude, location.accuracy, location.speedMps)) {
            SurveyedPointGate.Decision.RECORD -> {
                if (points.size >= maxPoints) points.removeFirst()
                points.addLast(Point(location.latitude, location.longitude, signalBucket(), clock(), kind, segment))
            }

            SurveyedPointGate.Decision.TOO_NEAR -> hearAgain(kind, signalBucket())
            SurveyedPointGate.Decision.REJECTED -> Unit
        }
    }

    /**
     * Adds a reading to the last point of its [kind], which the phone is still near. Wi-Fi and
     * Bluetooth keep the strongest one, since devices can arrive one at a time. Cellular keeps the
     * first one there was: a second SIM without service must not hide it.
     */
    private fun hearAgain(kind: Int, bucket: Int) {
        if (bucket == SignalBuckets.UNKNOWN) return
        val index = points.indexOfLast { it.kind == kind }
        if (index < 0) return
        val last = points[index]
        val keep = kind == SurveyedPointEntity.OBSERVED_CELLULAR && last.signalBucket != SignalBuckets.UNKNOWN
        points[index] = last.copy(
            signalBucket = if (keep) last.signalBucket else maxOf(last.signalBucket, bucket), lastHeardMs = clock()
        )
    }

    /** Clearing the survey points in Settings clears this too. */
    private fun dropIfCleared() {
        val generation = SurveyedPointStore.clearGeneration
        if (seenClearGeneration == generation) return
        seenClearGeneration = generation
        points.clear()
        gate.reset()
    }

    companion object {
        /** The [Point.kind] of a place only GNSS records came from. */
        const val KIND_GNSS = 0
        private const val MAX_POINTS = 20_000

        /** Counts across every trail, so a restarted survey service never repeats a segment. */
        private val segments = AtomicInteger()
    }
}
