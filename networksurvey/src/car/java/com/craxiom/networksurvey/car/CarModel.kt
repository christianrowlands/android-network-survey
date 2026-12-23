package com.craxiom.networksurvey.car

import android.content.Context
import com.craxiom.networksurvey.logging.db.SurveyDatabase
import com.craxiom.networksurvey.logging.db.dao.SurveyedPointFilter
import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.util.SignalBuckets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLngBounds

/** What every car screen shares: the map, the position, the towers and the survey. */
class CarModel(
    private val context: Context,
    val renderer: CarMapRenderer,
    val position: CarPositionSource,
    val survey: CarSurveyConnection,
) {
    val towers = CarTowerSource(context.applicationContext)
    private var selected: CarTower? = null
    private var shownFixNanos = 0L

    /** How many survey points the map shows. */
    var trailSize = 0
        private set

    /** Highlights [tower] on the map, or none. */
    fun select(tower: CarTower?) {
        if (selected == tower) return
        selected = tower
        showTowers()
    }

    /** Sends the latest position to the map, only when there is a new one. */
    fun showPosition() {
        val location = position.latest ?: return
        if (location.elapsedRealtimeNanos == shownFixNanos) return
        shownFixNanos = location.elapsedRealtimeNanos
        renderer.showPosition(location)
        renderer.showSelectedLine(selected, location)
    }

    fun showTowers() = renderer.showTowers(towers.towers.take(MAX_MAP_TOWERS), selected, position.latest)

    /**
     * Loads towers when the car has moved to a new area, and marks the one that is nearest now.
     *
     * @return true when the towers or the nearest one changed.
     */
    suspend fun refreshTowers(): Boolean {
        val location = position.latest ?: return false
        val nearest = towers.towers.firstOrNull()?.id
        val loaded = towers.refresh(location)
        if (!loaded) towers.sortFrom(location)
        val changed = loaded || towers.towers.firstOrNull()?.id != nearest
        if (changed) showTowers()
        return changed
    }

    /** Shows the stored survey points and, for surveys that store none, this drive's own trail. */
    suspend fun refreshTrail() {
        val bounds = renderer.bounds ?: return
        val thisDrive = survey.gateway?.finds()?.trail
        val dots = withContext(Dispatchers.IO) {
            val points = storedPoints(bounds) + thisDrive?.pointsIn(
                south = bounds.latitudeSouth, west = bounds.longitudeWest,
                north = bounds.latitudeNorth, east = bounds.longitudeEast, limit = MAX_POINTS
            ).orEmpty() + position.testTrail
            trailSize = points.size
            CarTrail.features(points)
        }
        renderer.showTrail(dots)
    }

    private fun storedPoints(bounds: LatLngBounds): List<SurveyTrail.Point> {
        val filter = SurveyedPointFilter()
        return SurveyDatabase.getInstance(context.applicationContext).surveyedPointDao().inBoundsRecent(
            south = bounds.latitudeSouth, west = bounds.longitudeWest,
            north = bounds.latitudeNorth, east = bounds.longitudeEast,
            kinds = filter.kinds, since = filter.since, missionId = filter.missionId,
            sources = filter.sources, uploadState = filter.uploadState, limit = MAX_POINTS
        ).map {
            // Only a cellular point's signal means cellular coverage
            val bucket = if (it.protocol == SurveyedPointEntity.PROTOCOL_NONE) SignalBuckets.UNKNOWN else it.signalBucket
            SurveyTrail.Point(it.latitude, it.longitude, bucket, it.time)
        }
    }

    private companion object {
        const val MAX_POINTS = 4_000
        const val MAX_MAP_TOWERS = 150
    }
}
