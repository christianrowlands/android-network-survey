package com.craxiom.networksurvey.ui.cellular.model

import com.craxiom.networksurvey.util.PlmnColorMapper
import org.json.JSONObject

/**
 * The gNB ID length the user set for each network (MCC-MNC). An NR Cell Identity (NCI) is a gNB
 * ID followed by a sector ID, but the operator chooses where the split falls (22 to 32 bits for
 * the gNB ID) and the network does not broadcast it, so the app only splits an NCI for a network
 * the user has named here. Immutable: changes return a new instance.
 *
 * A network matches at any MNC width ("234-15" and "234-015" are one network), the same way
 * provider color overrides match ([PlmnColorMapper.overrideKey]).
 *
 * The same type holds the lengths Network Survey suggests ([GnbIdSuggestions]), whose entries are
 * marked [Entry.suggested], and the two merged by [overlaidOn], where the user's length wins.
 */
class GnbIdLengths private constructor(private val byKey: Map<String, Entry>) {

    /**
     * One network's gNB ID length, with the MCC and MNC as the user entered them.
     *
     * @property suggested True for a length Network Survey suggests, false for one the user set.
     */
    data class Entry(val mcc: String, val mnc: String, val gnbIdBits: Int, val suggested: Boolean = false) {
        val option: GnbIdLengthOption get() = GnbIdLengthOption(gnbIdBits)
    }

    /** Every network with a length, ordered by MCC and then MNC. */
    val entries: List<Entry> = byKey.values.sortedWith(compareBy({ it.mcc.toIntOrNull() ?: 0 }, { it.mnc.toIntOrNull() ?: 0 }))

    val size: Int get() = byKey.size

    /** @return The gNB ID length set for the network, or null when there is none. */
    fun bitsFor(mcc: String, mnc: String): Int? = entryFor(mcc, mnc)?.gnbIdBits

    /** @return The gNB ID length set for a "MCC-MNC" network, or null when there is none or it is null. */
    fun bitsFor(plmn: String?): Int? = entryFor(plmn)?.gnbIdBits

    /** @return The network's entry, or null when it has no length. */
    fun entryFor(mcc: String, mnc: String): Entry? = byKey[PlmnColorMapper.overrideKey(mcc, mnc)]

    /** @return The entry of a "MCC-MNC" network, or null when it has no length or it is null. */
    fun entryFor(plmn: String?): Entry? = plmn?.let { byKey[PlmnColorMapper.overrideKey(it)] }

    /** @return [base]'s lengths with these on top: where both have a network, this one's wins. */
    fun overlaidOn(base: GnbIdLengths): GnbIdLengths = if (base.byKey.isEmpty()) this else GnbIdLengths(base.byKey + byKey)

    /** @return True when the network already has a length, at any MNC width. */
    fun contains(mcc: String, mnc: String): Boolean = PlmnColorMapper.overrideKey(mcc, mnc) in byKey

    /** @return These lengths with the network's set to [gnbIdBits], replacing any it had. */
    fun with(mcc: String, mnc: String, gnbIdBits: Int, suggested: Boolean = false): GnbIdLengths {
        require(GnbIdLengthOption.isValid(gnbIdBits)) { "gNB ID length out of range: $gnbIdBits" }
        return GnbIdLengths(byKey + (PlmnColorMapper.overrideKey(mcc, mnc) to Entry(mcc, mnc, gnbIdBits, suggested)))
    }

    /** @return These lengths without the network's. */
    fun without(mcc: String, mnc: String): GnbIdLengths = GnbIdLengths(byKey - PlmnColorMapper.overrideKey(mcc, mnc))

    /** @return The lengths as a JSON object of "MCC-MNC" to gNB ID bits. */
    fun toJson(): String = JSONObject().apply { entries.forEach { put("${it.mcc}-${it.mnc}", it.gnbIdBits) } }.toString()

    override fun equals(other: Any?): Boolean = other is GnbIdLengths && other.byKey == byKey

    override fun hashCode(): Int = byKey.hashCode()

    companion object {
        /** No network has a length, so no NCI is split. */
        val NONE = GnbIdLengths(emptyMap())

        /**
         * @return The lengths stored by [toJson]. Entries that are not "MCC-MNC" or have a length
         * out of range are skipped, so a bad entry costs only itself.
         * @throws org.json.JSONException when [json] is not a JSON object.
         */
        fun fromJson(json: String): GnbIdLengths {
            val jsonObject = JSONObject(json)
            var lengths = NONE
            for (key in jsonObject.keys()) {
                val separator = key.indexOf('-')
                val bits = jsonObject.optInt(key, -1)
                if (separator <= 0 || separator == key.length - 1 || !GnbIdLengthOption.isValid(bits)) continue
                val mcc = key.substring(0, separator)
                val mnc = key.substring(separator + 1)
                if (!lengths.contains(mcc, mnc)) lengths = lengths.with(mcc, mnc, bits)
            }
            return lengths
        }
    }
}
