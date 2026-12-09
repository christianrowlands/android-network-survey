package com.craxiom.networksurvey.ui.cellular.model

/**
 * One gNB ID length choice: [gnbBitCount] bits of the 36-bit NCI are the gNB ID and the rest
 * ([sectorBitCount]) the sector ID.
 */
data class GnbIdLengthOption(val gnbBitCount: Int) {
    val sectorBitCount: Int
        get() = NCI_BITS - gnbBitCount

    companion object {
        /** The number of bits in an NR Cell Identity. */
        const val NCI_BITS = 36

        /** The shortest gNB ID 3GPP TS 38.413 allows. */
        const val MIN_GNB_ID_BITS = 22

        /** The longest gNB ID 3GPP TS 38.413 allows. */
        const val MAX_GNB_ID_BITS = 32

        /** Every allowed length, shortest first. */
        val ALL: List<GnbIdLengthOption> = (MIN_GNB_ID_BITS..MAX_GNB_ID_BITS).map { GnbIdLengthOption(it) }

        /** @return True when [bits] is an allowed gNB ID length. */
        fun isValid(bits: Int): Boolean = bits in MIN_GNB_ID_BITS..MAX_GNB_ID_BITS
    }
}
