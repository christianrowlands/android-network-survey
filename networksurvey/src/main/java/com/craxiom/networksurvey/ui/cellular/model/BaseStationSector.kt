package com.craxiom.networksurvey.ui.cellular.model

import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity
import com.craxiom.networksurvey.model.CellularProtocol
import com.craxiom.networksurvey.util.CalculationUtils

/**
 * A cell ID split into the base station it belongs to and its sector: the eNB ID of an LTE ECI,
 * which is always 20 bits and 8 bits, or the gNB ID of an NR NCI, whose split the operator
 * chooses and so is only known for a network the user has set a length for ([GnbIdLengths]).
 *
 * @property isNr      True for a gNB and its sector, false for an eNB and its sector.
 * @property suggested True when the split uses a gNB ID length Network Survey suggests rather than
 *                     one the user set, so detail screens can say so.
 */
data class BaseStationSector(val isNr: Boolean, val baseStation: Long, val sector: Long, val suggested: Boolean = false) {
    companion object {
        /** @return The eNB ID and sector of an LTE ECI, or null when it is not a valid ECI. */
        fun lte(eci: Long): BaseStationSector? =
            if (eci in 1..MAX_CELL_ID) {
                BaseStationSector(
                    isNr = false,
                    baseStation = CalculationUtils.getEnodebIdFromCellId(eci.toInt()).toLong(),
                    sector = CalculationUtils.getSectorIdFromCellId(eci.toInt()).toLong(),
                )
            } else {
                null
            }

        /**
         * @return The gNB ID and sector of an NR NCI, or null when there is no gNB ID length or
         * the NCI is not valid.
         */
        fun nr(nci: Long, gnbIdBits: Int?, suggested: Boolean = false): BaseStationSector? =
            if (gnbIdBits != null && GnbIdLengthOption.isValid(gnbIdBits) && nci in 1..MAX_NCI) {
                BaseStationSector(
                    isNr = true,
                    baseStation = CalculationUtils.getGnbIdFromNci(nci, gnbIdBits),
                    sector = CalculationUtils.getSectorIdFromNci(nci, gnbIdBits),
                    suggested = suggested,
                )
            } else {
                null
            }
    }
}

/**
 * A cell's ID with the technology and network it belongs to: what it takes to split it with
 * [split]. Screens keep this rather than the split, so a gNB ID length set later shows on the
 * next draw.
 *
 * @property plmn The network as "MCC-MNC", or null when unknown (an NR cell is then not split).
 */
data class CellRef(val protocol: CellularProtocol, val plmn: String?, val cellId: Long) {

    /** @return The cell's base station and sector, or null when it cannot be split. */
    fun split(lengths: GnbIdLengths): BaseStationSector? = when (protocol) {
        CellularProtocol.LTE -> BaseStationSector.lte(cellId)
        CellularProtocol.NR -> lengths.entryFor(plmn).let { BaseStationSector.nr(cellId, it?.gnbIdBits, it?.suggested == true) }
        else -> null
    }

    companion object {
        /** @return The cell a survey point was taken on, or null for one that is neither LTE nor NR. */
        fun of(point: SurveyedPointEntity): CellRef? = when (point.protocol) {
            SurveyedPointEntity.PROTOCOL_LTE -> CellRef(CellularProtocol.LTE, point.plmn, point.cid)
            SurveyedPointEntity.PROTOCOL_NR -> CellRef(CellularProtocol.NR, point.plmn, point.cid)
            else -> null
        }
    }
}
