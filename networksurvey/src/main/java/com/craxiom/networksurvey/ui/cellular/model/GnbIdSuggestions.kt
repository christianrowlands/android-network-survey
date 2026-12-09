package com.craxiom.networksurvey.ui.cellular.model

import com.craxiom.networksurvey.util.PlmnColorMapper
import org.json.JSONObject

/**
 * The gNB ID lengths Network Survey suggests, from the table bundled with the app
 * (assets/[ASSET_NAME]). The tower service infers each length from public tower data and a person
 * approves it before it ships. A network the table marks mixed uses more than one length, so it
 * gets no suggestion.
 *
 * @property lengths        The suggested lengths, every entry marked [GnbIdLengths.Entry.suggested].
 * @property datasetVersion The table's version, or null when it has none.
 */
class GnbIdSuggestions private constructor(
    val lengths: GnbIdLengths,
    private val mixedKeys: Set<String>,
    val datasetVersion: String?,
) {
    /** @return True when the table says the network uses more than one length. */
    fun isMixed(mcc: String, mnc: String): Boolean = PlmnColorMapper.overrideKey(mcc, mnc) in mixedKeys

    companion object {
        /** The bundled table's file name in the assets folder. */
        const val ASSET_NAME = "gnb_id_lengths.json"

        private const val KEY_DATASET_VERSION = "dataset_version"
        private const val KEY_LENGTHS = "lengths"
        private const val KEY_MCC = "mcc"
        private const val KEY_MNC = "mnc"
        private const val KEY_GNB_ID_BITS = "gnb_id_bits"
        private const val KEY_MIXED = "mixed"

        /** No suggestions. */
        val NONE = GnbIdSuggestions(GnbIdLengths.NONE, emptySet(), null)

        /**
         * @return The suggestions in the table's JSON. A row without an MCC and MNC, or with a
         * length out of range and no mixed flag, is skipped, so a bad row costs only itself.
         * @throws org.json.JSONException when [json] is not a JSON object.
         */
        fun fromJson(json: String): GnbIdSuggestions {
            val root = JSONObject(json)
            val rows = root.optJSONArray(KEY_LENGTHS) ?: return NONE
            var lengths = GnbIdLengths.NONE
            val mixed = mutableSetOf<String>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val mcc = row.optString(KEY_MCC)
                val mnc = row.optString(KEY_MNC)
                if (mcc.isEmpty() || mnc.isEmpty()) continue
                val bits = if (row.isNull(KEY_GNB_ID_BITS)) -1 else row.optInt(KEY_GNB_ID_BITS, -1)
                when {
                    row.optBoolean(KEY_MIXED, false) -> mixed += PlmnColorMapper.overrideKey(mcc, mnc)
                    GnbIdLengthOption.isValid(bits) -> lengths = lengths.with(mcc, mnc, bits, suggested = true)
                }
            }
            return GnbIdSuggestions(lengths, mixed, root.optString(KEY_DATASET_VERSION).ifEmpty { null })
        }
    }
}
