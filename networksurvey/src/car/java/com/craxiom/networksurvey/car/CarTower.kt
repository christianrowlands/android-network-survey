package com.craxiom.networksurvey.car

import android.location.Location
import com.craxiom.networksurvey.data.api.Tower
import com.craxiom.networksurvey.model.CellularProtocol
import com.craxiom.networksurvey.ui.cellular.model.CellRef
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import kotlin.math.sqrt

/**
 * One cell site: the cells of one operator that share a base station, as a driver thinks of "a
 * tower". The position is an estimate from survey data.
 */
data class CarTower(
    val id: String,
    val mcc: String,
    val mnc: String,
    val latitude: Double,
    val longitude: Double,
    val technologies: Set<String>,
    val cellCount: Int,
    val samples: Int,
) {
    val plmn: String get() = "$mcc-$mnc"

    fun metersFrom(location: Location): Double = metersFrom(location.latitude, location.longitude)

    fun metersFrom(fromLatitude: Double, fromLongitude: Double): Double {
        val result = FloatArray(1)
        Location.distanceBetween(fromLatitude, fromLongitude, latitude, longitude, result)
        return result[0].toDouble()
    }
}

/**
 * Turns the tower service's cells into [CarTower] sites.
 *
 * A cell's position is the middle of where phones heard it, so a cell heard a few times on one
 * road sits on that road. A site is only shown when at least two of its cells were heard often
 * enough, and is placed in the middle of them, since its sectors point away from the tower.
 */
object CarTowerSites {
    private const val MIN_CELLS = 2
    private const val MIN_SAMPLES = 15

    /** Sites of one operator this close are one tower with several technologies. */
    private const val SAME_TOWER_METERS = 350.0

    fun from(cells: List<Tower>, gnbIdLengths: GnbIdLengths): List<CarTower> =
        cells.groupBy { siteKey(it, gnbIdLengths) }.map { (key, site) -> siteOf(key, site) }
            .groupBy { it.plmn }.values.flatMap(::mergeNeighbors)
            .filter { it.cellCount >= MIN_CELLS && it.samples >= MIN_SAMPLES }

    /** The cell's base station, or the cell itself when its ID cannot be split. */
    private fun siteKey(cell: Tower, gnbIdLengths: GnbIdLengths): String {
        val plmn = "${cell.mcc}-${cell.mnc}"
        val protocol = if (cell.radio == RADIO_NR) CellularProtocol.NR else CellularProtocol.LTE
        val baseStation = CellRef(protocol, plmn, cell.cid).split(gnbIdLengths)?.baseStation
        return "$plmn-${cell.radio}-${baseStation ?: "cell-${cell.cid}"}"
    }

    private fun siteOf(key: String, cells: List<Tower>): CarTower {
        val weight = cells.sumOf { weightOf(it.samples) }
        return CarTower(
            id = key, mcc = cells.first().mcc, mnc = cells.first().mnc,
            latitude = cells.sumOf { it.lat * weightOf(it.samples) } / weight,
            longitude = cells.sumOf { it.lon * weightOf(it.samples) } / weight,
            technologies = cells.mapTo(sortedSetOf()) { it.radio },
            cellCount = cells.size, samples = cells.sumOf { it.samples },
        )
    }

    private fun mergeNeighbors(sites: List<CarTower>): List<CarTower> {
        val merged = ArrayList<CarTower>()
        for (site in sites.sortedByDescending { it.cellCount * it.samples }) {
            val index = merged.indexOfFirst { it.metersFrom(site.latitude, site.longitude) < SAME_TOWER_METERS }
            if (index < 0) merged.add(site) else merged[index] = merged[index].let {
                it.copy(
                    technologies = it.technologies + site.technologies,
                    cellCount = it.cellCount + site.cellCount, samples = it.samples + site.samples,
                )
            }
        }
        return merged
    }

    /** A cell heard 400 times is a better estimate than one heard 4 times, but not 100 times better. */
    private fun weightOf(samples: Int): Double = sqrt(samples.coerceAtLeast(1).toDouble())

    const val RADIO_LTE = "LTE"
    const val RADIO_NR = "NR"
}
