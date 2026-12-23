package com.craxiom.networksurvey.car

import kotlin.math.abs
import kotlin.math.hypot

/** A tower marker on the screen, by its center in pixels. */
data class CarMarker(val towerId: String, val x: Float, val y: Float)

/** Picks towers out of the ones on the map: the one a tap means, and the ones that get a name. */
object CarTowerPick {
    /** Google's smallest touch target for a car screen. */
    const val TARGET_DP = 76
    private const val MAX_NAMES = 3

    /** @return the tower whose marker is nearest to the tap within a target of [target] pixels, or null. */
    fun tapped(x: Float, y: Float, target: Float, markers: List<CarMarker>): String? = markers
        .filter { abs(it.x - x) <= target / 2 && abs(it.y - y) <= target / 2 }
        .minByOrNull { hypot(it.x - x, it.y - y) }?.towerId

    /**
     * The operator names to write on the map, by tower ID: one for the nearest tower of each operator
     * [inView], so the driver learns what each color means.
     */
    fun names(nearestFirst: List<CarTower>, nameOf: (CarTower) -> String?, inView: (CarTower) -> Boolean): Map<String, String> =
        nearestFirst.asSequence()
            .mapNotNull { tower -> nameOf(tower)?.let { tower to it } }
            .filter { (tower, _) -> inView(tower) }
            .distinctBy { (_, name) -> name }
            .take(MAX_NAMES)
            .associate { (tower, name) -> tower.id to name }
}
