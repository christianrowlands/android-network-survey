package com.craxiom.networksurvey.survey.engine

import com.craxiom.messaging.BluetoothRecord
import com.craxiom.messaging.GnssRecord
import com.craxiom.networksurvey.logging.db.SurveyedPointLocation
import com.craxiom.networksurvey.model.CellularRecordWrapper
import com.craxiom.networksurvey.model.TowerKey
import com.craxiom.networksurvey.model.WifiRecordWrapper
import com.craxiom.networksurvey.survey.model.RecordType

/**
 * What the survey has found: how many different Wi-Fi networks and cells it heard, however often
 * each one was recorded, and the [trail] of where it has been. Only records that reached the
 * survey's destinations belong here, so nothing from a privacy zone ever does. Thread safe.
 *
 * A Wi-Fi network is one BSSID, so an access point that changes its address counts again. A cell
 * counts only when it can be identified, which leaves out most neighbor cells and every CDMA cell.
 */
class SurveyFinds(private val maxNetworks: Int = MAX_NETWORKS) {
    val trail = SurveyTrail()

    private val networks = HashSet<Long>()
    private val cells = HashSet<TowerKey>()

    fun onCellular(batch: List<CellularRecordWrapper>) {
        trail.onCellular(batch)
        synchronized(this) { batch.mapNotNullTo(cells, TowerKey::from) }
    }

    fun onWifi(records: List<WifiRecordWrapper>) {
        // Records a Scout held back were heard somewhere else, earlier
        trail.onOther(SurveyedPointLocation.fromWifi(WifiRecordWrapper.withoutLate(records)))
        synchronized(this) {
            for (record in records) {
                if (networks.size >= maxNetworks) return
                record.wifiBeaconRecord?.data?.bssid?.let(::toNumber)?.let(networks::add)
            }
        }
    }

    fun onBluetooth(records: List<BluetoothRecord>) = trail.onOther(SurveyedPointLocation.fromBluetooth(records))

    fun onGnss(record: GnssRecord) = trail.onOther(SurveyedPointLocation.fromGnss(record))

    /** @return How many different networks ([RecordType.WIFI]) and cells ([RecordType.CELLULAR]) this session heard. */
    @Synchronized
    fun uniqueCounts(): Map<RecordType, Long> =
        mapOf(RecordType.WIFI to networks.size.toLong(), RecordType.CELLULAR to cells.size.toLong())

    /** Starts the unique counts over, for a new session. The trail stays. */
    @Synchronized
    fun resetUniqueCounts() {
        networks.clear()
        cells.clear()
    }

    /** A BSSID as a number takes a fraction of the memory of its text. */
    private fun toNumber(bssid: String): Long? = bssid.replace(":", "").toLongOrNull(HEX)

    private companion object {
        const val HEX = 16

        /** Bounds the memory of a survey left running for weeks; the count stops here. */
        const val MAX_NETWORKS = 200_000
    }
}
