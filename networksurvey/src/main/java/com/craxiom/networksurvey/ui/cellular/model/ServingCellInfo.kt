package com.craxiom.networksurvey.ui.cellular.model

import com.craxiom.networksurvey.model.CellularRecordWrapper
import com.craxiom.networksurvey.util.CellularUtils
import java.io.Serializable

/** The latest serving cell of one SIM, which the map uses for its initial filters and overlay. */
data class ServingCellInfo(
    val servingCell: CellularRecordWrapper?,
    val subscriptionId: Int,
    val timestamp: Long = System.currentTimeMillis()
) : Serializable {
    /** True when the serving cell is on a satellite. It moves, so it is not at a tower's position. */
    val isSatellite: Boolean get() = servingCell?.isSatellite == true
}

/**
 * The IDs of the towers to highlight as serving: the selected SIM's, or every SIM's when none is
 * selected. A satellite cell has no tower, even if a tower database has an entry with its ID.
 */
fun servingTowerIds(servingCells: Map<Int, ServingCellInfo>, selectedSim: Int?): Set<String> {
    val shown = servingCells[selectedSim]?.let { listOf(it) } ?: servingCells.values
    return shown.filterNot { it.isSatellite }.map { CellularUtils.getTowerId(it) }.toSet()
}
