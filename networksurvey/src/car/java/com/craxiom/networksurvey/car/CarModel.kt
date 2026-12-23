package com.craxiom.networksurvey.car

import android.content.Context
import com.craxiom.networksurvey.survey.engine.SurveyPlan
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What every car screen shares: the map, the position, the towers and the survey. */
class CarModel(
    context: Context,
    val renderer: CarMapRenderer,
    val position: CarPositionSource,
    val survey: CarSurveyConnection,
    val towers: CarTowerSource = CarTowerSource(context.applicationContext),
) {
    private var selected: CarTower? = null

    /** The towers of the open list in row order, or none while it is closed. */
    private var listed: List<CarTower> = emptyList()

    /** The operator names on the map, by tower ID. */
    private var names: Map<String, String> = emptyMap()
    private var shownFixNanos = 0L

    /** What Start would do, or null until the survey service has said. */
    var plan: SurveyPlan? = null
        private set

    private val lineSource = CarLineSource(context, position, survey::gateway) { stretches ->
        renderer.showTrail(withContext(Dispatchers.Default) { CarTrail.features(stretches) })
    }

    /** What the survey line shows, for the color button and its list. */
    val line: CarLineState get() = lineSource.state

    /** Called when [line] changed. */
    var onLineChanged: () -> Unit by lineSource::onChanged

    /** How many places the drawn survey line goes through. */
    val trailSize: Int get() = lineSource.size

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

    fun showTowers() = renderer.showTowers(
        if (listed.isEmpty()) CarTowerMarks(towers.towers.take(MAX_MAP_TOWERS), selected, names = names)
        else CarTowerMarks(listed, numbered = true),
        position.latest
    )

    /** Shows only [towers] on the map, numbered as in the list, and fits them with the car. */
    fun openList(towers: List<CarTower>) {
        listed = towers
        showTowers()
        renderer.frame(towers)
    }

    fun closeList() {
        if (listed.isEmpty()) return
        listed = emptyList()
        showTowers()
    }

    /** Moves the operator names to the towers that are in view now. */
    fun refreshOperatorNames() {
        if (listed.isNotEmpty()) return
        val now = CarTowerPick.names(towers.towers.take(MAX_MAP_TOWERS), towers::knownName, renderer::shows)
        if (now == names) return
        names = now
        showTowers()
    }

    /** The tower behind a marker on the map, also when a reload has since left it out. */
    fun tower(id: String): CarTower? = (listed + towers.towers + listOfNotNull(selected)).firstOrNull { it.id == id }

    /** Why the map is empty or misses something, or null when all is well. */
    fun notice(mapMissing: Boolean = renderer.mapMissing): CarMapNotice? =
        CarMapNotice.of(position.allowed, position.turnedOn, position.latest != null, mapMissing, towers.failed)

    /** Reads what Start would do, unless a survey already runs. @return true when it changed. */
    suspend fun refreshPlan(): Boolean {
        if (survey.gateway?.state?.value?.isRecording == true) return false
        val now = survey.plan()
        if (now == plan) return false
        plan = now
        return true
    }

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

    /** Shows the roads this drive surveyed, only when they changed. */
    suspend fun refreshTrail() = lineSource.refresh()

    /** Colors the survey line by [kind], now and on later drives. */
    fun chooseColor(kind: SurveyedPointKind) = lineSource.choose(kind)

    private companion object {
        const val MAX_MAP_TOWERS = 150
    }
}
