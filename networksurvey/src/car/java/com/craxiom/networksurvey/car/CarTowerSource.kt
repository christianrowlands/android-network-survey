package com.craxiom.networksurvey.car

import android.content.Context
import android.location.Location
import android.os.SystemClock
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.data.api.Api
import com.craxiom.networksurvey.data.api.Tower
import com.craxiom.networksurvey.data.api.retrofit
import com.craxiom.networksurvey.data.plmn.PlmnRepository
import com.craxiom.networksurvey.data.plmn.PlmnResult
import com.craxiom.networksurvey.data.plmn.displayName
import com.craxiom.networksurvey.data.GnbIdLengthStore
import com.craxiom.networksurvey.ui.cellular.model.TowerSource
import com.craxiom.networksurvey.ui.cellular.model.buildBboxParam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.cos
import kotlin.math.round

/**
 * The towers around the car. Asks the tower service only after the car has moved well away from
 * the last answer and never more than once a minute, since every install shares one quota.
 * [CarTowerRetry] decides how soon a failed request is tried again.
 */
class CarTowerSource(private val context: Context) {
    /** One radio's cells, and where the car was when they were asked for. */
    private class Answer(val around: Location, val cells: List<Tower>)

    private val api: Api = retrofit.create(Api::class.java)

    /** The operators looked up so far, by MCC-MNC, with null for one that has no name. */
    private val names = HashMap<String, String?>()
    private val answers = HashMap<String, Answer>()
    private val retry = CarTowerRetry()
    private var nextTryMs = 0L
    private var lastFailed = false
    private var nextNamesMs = 0L

    /** Every tower of the answers in use, also the ones too far away to show right now. */
    private var allTowers: List<CarTower> = emptyList()

    /** The towers around the car, nearest first as of the last [sortFrom]. */
    var towers: List<CarTower> = emptyList()
        private set

    /** True once an answer arrived, so "none nearby" is never shown while still asking. */
    val loaded: Boolean get() = answers.isNotEmpty()

    /** True while the last request failed and there is nothing to show instead. */
    val failed: Boolean get() = lastFailed && towers.isEmpty()

    /** The operator's name for a driver, who would not know an MCC-MNC. */
    fun operatorName(tower: CarTower): String = knownName(tower) ?: context.getString(R.string.tower_provider_unknown)

    /** The operator's name, or null while it is not known. */
    fun knownName(tower: CarTower): String? = names[tower.plmn]

    /** Puts the nearest tower first, and leaves out the ones a long drive without signal left behind. */
    fun sortFrom(location: Location) {
        towers = allTowers.filter { it.metersFrom(location) < MAX_DISTANCE_METERS }.sortedBy { it.metersFrom(location) }
    }

    /** @return true when what the screens show changed. */
    suspend fun refresh(location: Location): Boolean {
        val outdated = RADIOS.filterNot { radio ->
            answers[radio]?.let { it.around.distanceTo(location) < RELOAD_AFTER_METERS } == true
        }
        val now = SystemClock.elapsedRealtime()
        if (outdated.isEmpty() || now < nextTryMs) return false
        nextTryMs = now + MIN_INTERVAL_MS

        var failure: CarTowerRetry.Failure? = null
        var answered = false
        for (radio in outdated) {
            when (val result = fetch(radio, location)) {
                is Result.Cells -> {
                    answers[radio] = Answer(location, result.cells)
                    answered = true
                }

                is Result.Failed -> {
                    failure = result.failure
                    break
                }
            }
        }
        lastFailed = failure != null
        nextTryMs = SystemClock.elapsedRealtime() + (failure?.let(retry::delayAfter) ?: MIN_INTERVAL_MS)
        if (failure == null) retry.reset()
        if (!answered) return failed

        // One radio's answer is worth showing even when the other one failed
        val cells = answers.values.flatMap { it.cells }
        allTowers = withContext(Dispatchers.Default) { CarTowerSites.from(cells, GnbIdLengthStore.effectiveLengths(context).value) }
        sortFrom(location)
        CarLog.event("towers: ${towers.size} sites from ${answers.keys.sorted()}")
        return true
    }

    /**
     * Looks up the nearest operators' names, which the map does not wait for. Stops at the first
     * failure and waits a minute, since every install shares this quota too.
     *
     * @return true when there are new ones.
     */
    suspend fun resolveNames(): Boolean {
        if (SystemClock.elapsedRealtime() < nextNamesMs) return false
        val known = names.size
        for (tower in towers.distinctBy { it.plmn }.take(MAX_OPERATORS)) {
            if (tower.plmn in names) continue
            if (!resolveName(tower)) {
                nextNamesMs = SystemClock.elapsedRealtime() + MIN_INTERVAL_MS
                break
            }
        }
        return names.size > known
    }

    private sealed interface Result {
        class Cells(val cells: List<Tower>) : Result
        class Failed(val failure: CarTowerRetry.Failure) : Result
    }

    private suspend fun fetch(radio: String, location: Location): Result {
        val bbox = boxAround(location) ?: return Result.Failed(CarTowerRetry.Failure.SERVER)
        return try {
            val response = withContext(Dispatchers.IO) { api.getTowers(bbox, radio, TowerSource.OpenCelliD.apiName) }
            if (response.isSuccessful) return Result.Cells(response.body()?.cells.orEmpty())
            CarLog.event("towers: $radio request returned ${response.code()}")
            Result.Failed(CarTowerRetry.Failure.SERVER)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            CarLog.failure("towers: $radio request did not get through", e)
            Result.Failed(CarTowerRetry.Failure.NO_CONNECTION)
        } catch (e: Exception) {
            CarLog.failure("towers: $radio request failed", e)
            Result.Failed(CarTowerRetry.Failure.SERVER)
        }
    }

    /** The area to ask for. Its center is rounded to about a kilometer, so the request never says exactly where the car is. */
    private fun boxAround(location: Location): String? {
        val latitude = round(location.latitude / CENTER_STEP_DEGREES) * CENTER_STEP_DEGREES
        val longitude = round(location.longitude / CENTER_STEP_DEGREES) * CENTER_STEP_DEGREES
        val longitudeSpan = RADIUS_DEGREES / cos(Math.toRadians(latitude)).coerceAtLeast(MIN_COSINE)
        return buildBboxParam(
            latitude - RADIUS_DEGREES, longitude - longitudeSpan, latitude + RADIUS_DEGREES, longitude + longitudeSpan
        )
    }

    /** @return false when the lookup failed. An operator without a name is not asked for again. */
    private suspend fun resolveName(tower: CarTower): Boolean {
        val result = PlmnRepository.getInstance().resolve(tower.mcc, tower.mnc) as? PlmnResult.Loaded ?: return false
        names[tower.plmn] = result.records.firstNotNullOfOrNull { it.displayName()?.trim()?.ifEmpty { null } }
        return true
    }

    private companion object {
        val RADIOS = listOf(CarTowerSites.RADIO_LTE, CarTowerSites.RADIO_NR)
        const val RADIUS_DEGREES = 0.05
        const val CENTER_STEP_DEGREES = 0.01
        const val MIN_COSINE = 0.1
        const val RELOAD_AFTER_METERS = 2_500f

        /** Past the corner of the area asked for, plus the drive until the next request. */
        const val MAX_DISTANCE_METERS = 12_000.0
        const val MIN_INTERVAL_MS = 60_000L
        const val MAX_OPERATORS = 8
    }
}
